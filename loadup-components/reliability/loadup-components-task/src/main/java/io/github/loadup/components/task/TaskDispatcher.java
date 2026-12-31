/*
 * Copyright (C) 2026 LoadUp Cloud
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.loadup.components.task;

import io.github.loadup.commons.enums.CommonResultCodeEnum;
import io.github.loadup.commons.error.CommonException;
import io.github.loadup.commons.log.DigestLog;
import io.github.loadup.commons.log.LogUtil;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.MDC;

/** Dispatches due tasks to their registered handlers. */
public final class TaskDispatcher implements AutoCloseable {
    private final Map<String, List<CompletableFuture<Void>>> active = new HashMap<>();
    private final Map<String, DeliveryPool> routes;
    private final List<DeliveryPool> pools;
    // Reject scans that started before a stop, even if recovery finishes after resume.
    private volatile Object lifecycle = new Object();
    private boolean closed;
    private final AtomicBoolean claimed = new AtomicBoolean();

    boolean consumeActivity() {
        return claimed.getAndSet(false);
    }

    private final JdbcTaskRepository repository;
    private final TaskProperties properties;
    private final Map<String, TaskHandler> handlers;
    private final List<String> taskTypes;
    private final MeterRegistry metrics;
    private final ObservationRegistry observations;

    public TaskDispatcher(
            JdbcTaskRepository repository,
            TaskProperties properties,
            List<TaskHandler> handlers,
            MeterRegistry metrics) {
        this(repository, properties, handlers, metrics, ObservationRegistry.NOOP);
    }

    public TaskDispatcher(
            JdbcTaskRepository repository,
            TaskProperties properties,
            List<TaskHandler> handlers,
            MeterRegistry metrics,
            ObservationRegistry observations) {
        this.repository = repository;
        this.properties = properties;
        this.metrics = metrics;
        this.observations = observations;
        Map<String, TaskHandler> registry = new HashMap<>();
        for (TaskHandler handler : handlers) {
            String type = TaskSubmission.required(handler.taskType(), "taskType", 128);
            if (registry.putIfAbsent(type, handler) != null) {
                throw new IllegalArgumentException("Duplicate task type: " + type);
            }
        }
        this.handlers = Map.copyOf(registry);
        String configuredType = properties.getTaskType();
        this.taskTypes = this.handlers.keySet().stream()
                .filter(type -> configuredType == null || configuredType.equals(type))
                .sorted()
                .toList();
        properties.validate();
        Map<String, DeliveryPool> routing = new HashMap<>();
        var shared = new ArrayList<String>();
        for (String type : taskTypes) {
            int dedicated = properties.policy(type).getDedicatedThreads();
            if (dedicated == 0) {
                shared.add(type);
            } else {
                routing.put(type, new DeliveryPool("dedicated." + type, dedicated, 1));
            }
        }
        if (!shared.isEmpty()) {
            var pool = new DeliveryPool("shared", properties.getWorkerThreads(), shared.size());
            shared.forEach(type -> routing.put(type, pool));
        }
        routes = Map.copyOf(routing);
        pools = routes.values().stream().distinct().toList();
    }

    boolean hasHandlers() {
        return !taskTypes.isEmpty();
    }

    private final class DeliveryPool {
        private final String name;
        private final int threads;
        private final int parallelism;
        private final int capacity;
        private final Timer waitTime;
        private volatile ThreadPoolExecutor executor;

        private DeliveryPool(String name, int threads, int typeCount) {
            this.name = name;
            this.threads = threads;
            parallelism = typeCount == 1 ? threads : Math.max(1, threads / 2);
            capacity = Math.multiplyExact(typeCount, parallelism);
            executor = newExecutor();
            var tags = Tags.of("pool", name);
            waitTime = metrics == null ? null : metrics.timer("loadup.task.pool.wait", tags);
            if (metrics != null) {
                metrics.gauge("loadup.task.pool.active", tags, this, p -> p.executor.getActiveCount());
                metrics.gauge(
                        "loadup.task.pool.queued",
                        tags,
                        this,
                        p -> p.executor.getQueue().size());
            }
        }

        private ThreadPoolExecutor newExecutor() {
            var pool = new ThreadPoolExecutor(
                    threads,
                    threads,
                    30,
                    TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(capacity),
                    Thread.ofPlatform()
                            .daemon()
                            .name("loadup-task-delivery-" + name + "-", 0)
                            .inheritInheritableThreadLocals(false)
                            .factory());
            pool.allowCoreThreadTimeOut(true);
            return pool;
        }
    }

    /** Automatic triggers only wake idle types. A busy type cannot delay the next poll. */
    void poll() {
        if (hasHandlers()) {
            repository.withoutTransaction(() -> scan(new AtomicBoolean(), properties.getMaxBatchesPerPoll()));
        }
    }

    /** Manual callers wait for the batches they started, outside the caller transaction. */
    public void execute() {
        if (!hasHandlers() || Thread.currentThread().isInterrupted()) {
            return;
        }
        repository.withoutTransaction(() -> {
            var interrupted = new AtomicBoolean();
            scan(interrupted, 1).join();
            if (interrupted.get()) {
                Thread.currentThread().interrupt();
            }
        });
    }

    private CompletableFuture<Void> scan(AtomicBoolean interrupted, int batches) {
        var generation = lifecycle;
        if (generation == null || Thread.currentThread().isInterrupted()) {
            return CompletableFuture.completedFuture(null);
        }
        repository.recoverExpired(taskTypes);
        return startBatches(generation, interrupted, batches);
    }

    private synchronized CompletableFuture<Void> startBatches(
            Object generation, AtomicBoolean interrupted, int batches) {
        if (generation != lifecycle || Thread.currentThread().isInterrupted()) {
            return CompletableFuture.completedFuture(null);
        }
        var started = new ArrayList<CompletableFuture<Void>>();
        for (String type : taskTypes) {
            var slots = active.computeIfAbsent(type, ignored -> new ArrayList<>());
            slots.removeIf(CompletableFuture::isDone);
            var handler = handlers.get(type);
            // Reuse the same delivery slots for back-to-back batches. An empty claim ends the run.
            var budget = new AtomicInteger(Math.multiplyExact(properties.getBatchSize(), batches));
            // Reserve capacity for other types even when one handler opts into parallel delivery.
            var pool = routes.get(type);
            int workers =
                    handler.supportsConcurrentExecution() ? Math.min(pool.parallelism, properties.getBatchSize()) : 1;
            workers -= slots.size();
            if (workers <= 0) {
                continue;
            }
            var deliveries = new ArrayList<CompletableFuture<Void>>(workers);
            for (int i = 0; i < workers; i++) {
                var delivery = new Delivery(pool, type, budget, interrupted);
                deliveries.add(delivery.done);
                delivery.enqueue();
                slots.add(delivery.done);
            }
            var batch = CompletableFuture.allOf(deliveries.toArray(CompletableFuture[]::new));
            batch.whenComplete((unused, failure) -> {
                if (failure != null) {
                    var cause = failure.getCause() == null ? failure : failure.getCause();
                    LogUtil.error(
                            TaskDispatcher.class,
                            "Task batch failed type={} errorType={}",
                            type,
                            cause.getClass().getSimpleName());
                }
            });
            started.add(batch);
        }
        return CompletableFuture.allOf(started.toArray(CompletableFuture[]::new));
    }

    // At most one queued runnable per delivery slot. Yield to other types after every claim.
    private final class Delivery implements Runnable {
        private final ExecutorService pool;
        private final Timer waitTime;
        private long queuedAt;
        private final String type;
        private final AtomicInteger budget;
        private final AtomicBoolean interrupted;
        private final CompletableFuture<Void> done = new CompletableFuture<>();

        private Delivery(DeliveryPool route, String type, AtomicInteger budget, AtomicBoolean interrupted) {
            this.pool = route.executor;
            this.waitTime = route.waitTime;
            this.type = type;
            this.budget = budget;
            this.interrupted = interrupted;
        }

        private void enqueue() {
            queuedAt = System.nanoTime();
            pool.execute(this);
        }

        @Override
        public void run() {
            try {
                if (waitTime != null) {
                    waitTime.record(System.nanoTime() - queuedAt, TimeUnit.NANOSECONDS);
                }
                if (deliverOne() && budget.get() > 0 && !pool.isShutdown()) {
                    enqueue();
                } else {
                    done.complete(null);
                }
            } catch (RejectedExecutionException failure) {
                if (pool.isShutdown()) {
                    done.complete(null);
                } else {
                    done.completeExceptionally(failure);
                }
            } catch (RuntimeException failure) {
                done.completeExceptionally(failure);
            } catch (Error failure) {
                done.completeExceptionally(failure);
                throw failure;
            }
        }

        private boolean deliverOne() {
            if (lifecycle == null || pool.isShutdown() || budget.getAndDecrement() <= 0) {
                return false;
            }
            var next = repository.claim(List.of(type));
            if (next.isEmpty()) {
                return false;
            }
            claimed.set(true);
            dispatch(next.orElseThrow(), handlers.get(type));
            if (Thread.currentThread().isInterrupted()) {
                interrupted.set(true);
                return false;
            }
            return true;
        }
    }

    synchronized void resume() {
        if (!closed && lifecycle == null) {
            for (var pool : pools) {
                pool.executor = pool.newExecutor();
            }
            lifecycle = new Object();
        }
    }

    synchronized void stop() {
        // Queued deliveries have not claimed a row. Release waiters without executing them.
        lifecycle = null;
        for (var pool : pools) {
            for (var pending : pool.executor.shutdownNow()) {
                ((Delivery) pending).done.complete(null);
            }
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        stop();
    }

    private void dispatch(JdbcTaskRepository.Claim claim, TaskHandler handler) {
        Map<String, String> previous = MDC.getCopyOfContextMap();
        long started = System.nanoTime();
        String outcome = "failure";
        Observation observation = Observation.createNotStarted("loadup.task.handle", observations);
        var digest = DigestLog.open(TaskDispatcher.class, "task", "HANDLE")
                .field("eventId", claim.event().id())
                .field("taskType", claim.event().taskType())
                .field("attempt", claim.attempt())
                .field("handler", handler.getClass().getSimpleName());
        try {
            MDC.clear();
            if (claim.event().traceId() != null) {
                MDC.put("originTraceId", claim.event().traceId());
            }
            observation.start();
            try (Observation.Scope unusedScope = observation.openScope()) {
                digest.field("traceId", MDC.get("traceId")).field("spanId", MDC.get("spanId"));
                try {
                    if (handler instanceof GuardedTaskHandler guarded) {
                        guarded.handle(claim.event(), () -> repository.requireOwner(claim));
                    } else {
                        handler.handle(claim.event());
                    }
                } catch (Exception exception) {
                    throw new HandlerFailure(exception);
                }
                outcome = repository.complete(claim) ? "success" : "lease_lost";
            }
        } catch (Exception exception) {
            Exception failure = exception instanceof HandlerFailure wrapper ? wrapper.failure : exception;
            digest.field("exceptionType", failure.getClass().getSimpleName());
            observation.error(new IllegalStateException(
                    "Task handler failed: " + failure.getClass().getSimpleName()));
            outcome = repository.fail(claim, failure) ? "failure" : "lease_lost";
            LogUtil.warn(
                    TaskDispatcher.class,
                    "Task delivery failed eventId={} attempt={} errorType={}",
                    claim.event().id(),
                    claim.attempt(),
                    failure.getClass().getSimpleName());
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        } finally {
            try {
                if ("success".equals(outcome)) digest.success();
                else if ("lease_lost".equals(outcome)) digest.result("UNKNOWN", "LEASE_LOST");
                else digest.result("SYS_FAILURE", "DELIVERY_FAILED");
                digest.close();
                observation.stop();
                if (metrics != null) {
                    metrics.timer("loadup.task.delivery", "outcome", outcome)
                            .record(System.nanoTime() - started, TimeUnit.NANOSECONDS);
                }
            } finally {
                if (previous == null) {
                    MDC.clear();
                } else {
                    MDC.setContextMap(previous);
                }
            }
        }
    }

    private static final class HandlerFailure extends CommonException {
        private final Exception failure;

        HandlerFailure(Exception failure) {
            super(CommonResultCodeEnum.SYS_ERROR, failure);
            this.failure = failure;
        }
    }
}
