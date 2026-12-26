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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.loadup.commons.context.ContextHolder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class TaskWorkerTest {
    private static TaskProperties properties() {
        TaskProperties properties = new TaskProperties();
        properties.setBatchSize(1);
        return properties;
    }

    private static JdbcTaskRepository.Claim claim(String traceId) {
        return claim("payment.completed", "event-id", traceId);
    }

    private static JdbcTaskRepository.Claim claim(String taskType, String eventId, String traceId) {
        return new JdbcTaskRepository.Claim(
                new TaskExecution(
                        eventId,
                        TaskSubmission.immediate(taskType, "order-id", "{}"),
                        Instant.parse("2026-10-14T00:00:00Z"),
                        traceId),
                "lease-token",
                1);
    }

    private static TaskHandler handler(HandlerAction action) {
        return handler("payment.completed", action);
    }

    private static TaskHandler handler(String taskType, HandlerAction action) {
        return new TaskHandler() {
            public String taskType() {
                return taskType;
            }

            public void handle(TaskExecution event) throws Exception {
                action.handle(event);
            }
        };
    }

    @AfterEach
    void clearThreadState() {
        MDC.clear();
        Thread.interrupted();
    }

    @Test
    void guardedHandlerLocksTheExactDispatchClaim() {
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    ((Runnable) call.getArgument(0)).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var claim = claim("trace");
        when(repository.claim(List.of("payment.completed"))).thenReturn(Optional.of(claim));
        when(repository.complete(claim)).thenReturn(true);
        var handler = new GuardedTaskHandler() {
            public String taskType() {
                return "payment.completed";
            }

            public void handle(TaskExecution event, TaskLeaseGuard guard) {
                assertThat(event).isSameAs(claim.event());
                guard.lock();
            }
        };
        var metrics = new SimpleMeterRegistry();
        try {
            new TaskDispatcher(repository, properties(), List.of(handler), metrics).execute();
        } finally {
            metrics.close();
        }
        verify(repository).requireOwner(claim);
        verify(repository).complete(claim);
    }

    @Test
    void guardLockFailureFailsTheClaimWithOriginalExceptionInsteadOfCompleting() {
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    ((Runnable) call.getArgument(0)).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var claim = claim("trace");
        when(repository.claim(List.of("payment.completed"))).thenReturn(Optional.of(claim));
        var failure = new IllegalStateException("Task lease lost");
        doThrow(failure).when(repository).requireOwner(claim);
        when(repository.fail(claim, failure)).thenReturn(true);
        var handler = new GuardedTaskHandler() {
            public String taskType() {
                return "payment.completed";
            }

            public void handle(TaskExecution event, TaskLeaseGuard guard) {
                assertThat(event).isSameAs(claim.event());
                guard.lock();
            }
        };
        var metrics = new SimpleMeterRegistry();
        try {
            new TaskDispatcher(repository, properties(), List.of(handler), metrics).execute();
        } finally {
            metrics.close();
        }
        verify(repository).requireOwner(claim);
        verify(repository, never()).complete(any());
        verify(repository).fail(claim, failure);
    }

    @Test
    void successfulDispatchRestoresTraceContextAndLeavesCallerState() {
        JdbcTaskRepository repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    ((Runnable) call.getArgument(0)).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var claim = claim("trace-origin");
        when(repository.claim(List.of("payment.completed"))).thenReturn(Optional.of(claim));
        when(repository.complete(claim)).thenReturn(true);
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        try {
            TaskHandler handler = handler(event -> {
                assertThat(MDC.get("originTraceId")).isEqualTo("trace-origin");
                assertThat(MDC.get("caller")).isNull();
                assertThat(event).isSameAs(claim.event());
            });
            TaskDispatcher dispatcher = new TaskDispatcher(repository, properties(), List.of(handler), metrics);
            MDC.put("caller", "preserved");
            dispatcher.execute();
            assertThat(MDC.get("caller")).isEqualTo("preserved");
            assertThat(MDC.get("originTraceId")).isNull();
            assertThat(metrics.get("loadup.task.delivery")
                            .tag("outcome", "success")
                            .timer()
                            .count())
                    .isEqualTo(1);
            verify(repository).complete(claim);
            verify(repository, never()).fail(any(), any());
        } finally {
            metrics.close();
        }
    }

    @Test
    void lostLeaseIsMeasuredWithoutMarkingAnotherWorkersEventFailed() {
        JdbcTaskRepository repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    ((Runnable) call.getArgument(0)).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var claim = claim(null);
        when(repository.claim(List.of("payment.completed"))).thenReturn(Optional.of(claim));
        when(repository.complete(claim)).thenReturn(false);
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        try {
            TaskDispatcher dispatcher =
                    new TaskDispatcher(repository, properties(), List.of(handler(event -> {})), metrics);
            dispatcher.execute();
            assertThat(metrics.get("loadup.task.delivery")
                            .tag("outcome", "lease_lost")
                            .timer()
                            .count())
                    .isEqualTo(1);
            assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
            verify(repository, never()).fail(any(), any());
        } finally {
            metrics.close();
        }
    }

    @Test
    void checkedHandlerFailureKeepsOriginalFailureForRetryAndRestoresContext() {
        JdbcTaskRepository repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    ((Runnable) call.getArgument(0)).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var claim = claim(null);
        when(repository.claim(List.of("payment.completed"))).thenReturn(Optional.of(claim));
        Exception failure = new Exception("synthetic failure");
        when(repository.fail(claim, failure)).thenReturn(true);
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        try {
            TaskDispatcher dispatcher = new TaskDispatcher(
                    repository,
                    properties(),
                    List.of(handler(event -> {
                        throw failure;
                    })),
                    metrics);
            dispatcher.execute();
            verify(repository).fail(claim, failure);
            verify(repository, never()).complete(any());
            assertThat(metrics.get("loadup.task.delivery")
                            .tag("outcome", "failure")
                            .timer()
                            .count())
                    .isEqualTo(1);
        } finally {
            metrics.close();
        }
    }

    @Test
    void noHandlersSkipTheQueueAndDuplicateHandlersAreRejected() {
        JdbcTaskRepository repository = mock(JdbcTaskRepository.class);
        var dispatcher = new TaskDispatcher(repository, properties(), List.of(), null);
        dispatcher.execute();
        var worker = new TaskWorker(dispatcher, properties());
        worker.start();
        assertThat(worker.isAutoStartup()).isFalse();
        assertThat(worker.isRunning()).isFalse();
        verifyNoInteractions(repository);
        TaskHandler handler = handler(event -> {});
        assertThatThrownBy(() -> new TaskDispatcher(repository, properties(), List.of(handler, handler), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate task type");
    }

    @Test
    void workerRequiresBothDispatcherAndSettings() {
        var settings = properties();
        var dispatcher = new TaskDispatcher(mock(JdbcTaskRepository.class), settings, List.of(), null);
        assertThatThrownBy(() -> new TaskWorker(null, settings)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TaskWorker(dispatcher, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void configuredTaskTypeLimitsTheClaimsEvenWithOtherHandlersRegistered() {
        var settings = properties();
        settings.setTaskType("payment.completed");
        var repository = mock(JdbcTaskRepository.class);
        when(repository.claim(List.of("payment.completed"))).thenReturn(Optional.empty());
        doAnswer(call -> {
                    ((Runnable) call.getArgument(0)).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var other = mock(TaskHandler.class);
        when(other.taskType()).thenReturn("refund.completed");
        new TaskDispatcher(repository, settings, List.of(handler(event -> {}), other), null).execute();
        verify(repository).claim(List.of("payment.completed"));
        verify(repository).recoverExpired(List.of("payment.completed"));
    }

    @Test
    void scansReadyTypesWithinEachTypeBudgetAndRecoversOnlyOnce() {
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    call.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        when(repository.claim(List.of("payment.completed")))
                .thenReturn(
                        Optional.of(claim("payment.completed", "payment-1", null)),
                        Optional.of(claim("payment.completed", "payment-2", null)),
                        Optional.of(claim("payment.completed", "payment-3", null)));
        when(repository.claim(List.of("payment.expired"))).thenReturn(Optional.empty());
        when(repository.claim(List.of("refund.completed")))
                .thenReturn(Optional.of(claim("refund.completed", "refund-1", null)), Optional.empty());
        when(repository.complete(any())).thenReturn(true);
        var delivered = new CopyOnWriteArrayList<String>();
        HandlerAction delivery = event -> delivered.add(event.id());
        var settings = properties();
        settings.setBatchSize(2);
        var handlers =
                List.of(handler("refund.completed", delivery), handler("payment.expired", delivery), handler(delivery));

        new TaskDispatcher(repository, settings, handlers, null).execute();

        assertThat(delivered).containsExactlyInAnyOrder("payment-1", "refund-1", "payment-2");
        assertThat(delivered.indexOf("payment-1")).isLessThan(delivered.indexOf("payment-2"));
        verify(repository).recoverExpired(List.of("payment.completed", "payment.expired", "refund.completed"));
        verify(repository, times(2)).claim(List.of("payment.completed"));
        verify(repository).claim(List.of("payment.expired"));
        verify(repository, times(2)).claim(List.of("refund.completed"));
    }

    @Test
    void blockedTypeDoesNotDelayAnotherPollOrAllowOverlappingSerialClaims() throws Exception {
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    call.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var fast = new CountDownLatch(2);
        var slowHandler = handler("merchant.notify", event -> {
            entered.countDown();
            release.await(10, TimeUnit.SECONDS);
        });
        var fastHandler = handler(event -> fast.countDown());
        when(repository.claim(List.of("merchant.notify")))
                .thenReturn(Optional.of(claim("merchant.notify", "notify", null)));
        when(repository.claim(List.of("payment.completed")))
                .thenReturn(
                        Optional.of(claim("payment.completed", "one", null)),
                        Optional.of(claim("payment.completed", "two", null)),
                        Optional.empty());
        when(repository.complete(any())).thenReturn(true);
        var settings = properties();
        settings.setPollInterval(Duration.ofMillis(20));
        try (var dispatcher = new TaskDispatcher(repository, settings, List.of(slowHandler, fastHandler), null)) {
            var worker = new TaskWorker(dispatcher, settings);
            try {
                worker.start();
                assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
                assertThat(fast.await(3, TimeUnit.SECONDS)).isTrue();
                verify(repository).claim(List.of("merchant.notify"));
            } finally {
                release.countDown();
                worker.stop();
            }
        }
    }

    @Test
    void saturatedSharedPoolDoesNotBlockRecoveryOrPreclaimQueuedWork() throws Exception {
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    call.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var settings = properties();
        settings.setWorkerThreads(1);
        var recovery = new TaskProperties.Policy();
        recovery.setDedicatedThreads(1);
        settings.setTypes(Map.of("payment.recover", recovery));
        var blocked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var recovered = new CountDownLatch(1);
        var handlers = List.of(
                handler("a.notify", event -> {
                    blocked.countDown();
                    release.await(10, TimeUnit.SECONDS);
                }),
                handler("b.project", event -> {}),
                handler("payment.recover", event -> {
                    if (blocked.await(3, TimeUnit.SECONDS)) {
                        recovered.countDown();
                    }
                }));
        for (var handler : handlers) {
            String type = handler.taskType();
            when(repository.claim(List.of(type))).thenReturn(Optional.of(claim(type, type, null)));
        }
        when(repository.complete(any())).thenReturn(true);
        var metrics = new SimpleMeterRegistry();
        try (var dispatcher = new TaskDispatcher(repository, settings, handlers, metrics)) {
            dispatcher.poll();
            assertThat(recovered.await(4, TimeUnit.SECONDS)).isTrue();
            verify(repository, never()).claim(List.of("b.project"));
            assertThat(metrics.get("loadup.task.pool.active")
                            .tag("pool", "shared")
                            .gauge()
                            .value())
                    .isEqualTo(1);
            assertThat(metrics.get("loadup.task.pool.queued")
                            .tag("pool", "shared")
                            .gauge()
                            .value())
                    .isEqualTo(1);
            assertThat(metrics.get("loadup.task.pool.wait")
                            .tag("pool", "dedicated.payment.recover")
                            .timer()
                            .count())
                    .isOne();
        } finally {
            release.countDown();
            metrics.close();
        }
    }

    @Test
    void restartRecreatesBothPoolsAndKeepsTheirMetrics() {
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    call.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var settings = properties();
        var policy = new TaskProperties.Policy();
        policy.setDedicatedThreads(1);
        settings.setTypes(Map.of("order.close", policy));
        var handlers = List.of(handler("order.close", event -> {}), handler("order.notify", event -> {}));
        var metrics = new SimpleMeterRegistry();
        try (var dispatcher = new TaskDispatcher(repository, settings, handlers, metrics)) {
            dispatcher.execute();
            dispatcher.stop();
            dispatcher.execute();
            dispatcher.resume();
            dispatcher.execute();
            for (String pool : List.of("shared", "dedicated.order.close")) {
                assertThat(metrics.get("loadup.task.pool.wait")
                                .tag("pool", pool)
                                .timer()
                                .count())
                        .isEqualTo(2);
            }
            verify(repository, times(2)).claim(List.of("order.close"));
            verify(repository, times(2)).claim(List.of("order.notify"));
        } finally {
            metrics.close();
        }
    }

    @Test
    void stoppingInterruptsRunningHandlersAndDiscardsUnclaimedWork() throws Exception {
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    call.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var entered = new CountDownLatch(4);
        var interrupted = new CountDownLatch(4);
        var release = new CountDownLatch(1);
        HandlerAction blocking = event -> {
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException failure) {
                interrupted.countDown();
                throw failure;
            }
        };
        var handlers = List.of(
                handler("a", blocking),
                handler("b", blocking),
                handler("c", blocking),
                handler("d", blocking),
                handler("e", blocking));
        for (var handler : handlers) {
            String type = handler.taskType();
            when(repository.claim(List.of(type))).thenReturn(Optional.of(claim(type, type, null)));
        }
        try (var dispatcher = new TaskDispatcher(repository, properties(), handlers, null)) {
            dispatcher.poll();
            assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
            dispatcher.stop();
            assertThat(interrupted.await(3, TimeUnit.SECONDS)).isTrue();
            verify(repository, never()).claim(List.of("e"));
            verify(repository, times(4)).claim(any());
        } finally {
            release.countDown();
        }
    }

    @Test
    void idleSlotCanRestartWhileAnotherClaimIsBlocked() throws Exception {
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    call.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var handler = mock(TaskHandler.class);
        when(handler.taskType()).thenReturn("payment.completed");
        when(handler.supportsConcurrentExecution()).thenReturn(true);
        var release = new CountDownLatch(1);
        var entered = new CountDownLatch(1);
        var resumed = new CountDownLatch(1);
        var calls = new AtomicInteger();
        when(repository.claim(List.of("payment.completed"))).thenAnswer(call -> switch (calls.incrementAndGet()) {
            case 1 -> Optional.of(claim("payment.completed", "one", null));
            case 3 -> Optional.of(claim("payment.completed", "two", null));
            default -> Optional.empty();
        });
        doAnswer(call -> {
                    if (entered.getCount() > 0) {
                        entered.countDown();
                        release.await(5, TimeUnit.SECONDS);
                    } else {
                        resumed.countDown();
                    }
                    return null;
                })
                .when(handler)
                .handle(any());
        var settings = properties();
        settings.setWorkerThreads(2);
        settings.setBatchSize(2);
        try (var dispatcher = new TaskDispatcher(repository, settings, List.of(handler), null)) {
            dispatcher.poll();
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            for (int i = 0; i < 100 && !resumed.await(10, TimeUnit.MILLISECONDS); i++) {
                dispatcher.poll();
            }
            assertThat(resumed.getCount()).isZero();
        } finally {
            release.countDown();
        }
    }

    @Test
    void parallelHandlerSharesItsBatchLimitAcrossWorkers() throws Exception {
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    call.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var handler = mock(TaskHandler.class);
        when(handler.taskType()).thenReturn("payment.completed");
        when(handler.supportsConcurrentExecution()).thenReturn(true);
        var entered = new CountDownLatch(2);
        doAnswer(call -> {
                    entered.countDown();
                    assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
                    return null;
                })
                .when(handler)
                .handle(any());
        when(repository.claim(List.of("payment.completed")))
                .thenReturn(
                        Optional.of(claim("payment.completed", "one", null)),
                        Optional.of(claim("payment.completed", "two", null)));
        var settings = properties();
        settings.setBatchSize(2);
        try (var dispatcher = new TaskDispatcher(repository, settings, List.of(handler), null)) {
            dispatcher.execute();
        }
        verify(repository, times(2)).claim(List.of("payment.completed"));
        verify(repository, times(2)).complete(any());
    }

    @Test
    void emptyQueueStopsAndInterruptedHandlerPreventsFurtherClaims() {
        JdbcTaskRepository empty = mock(JdbcTaskRepository.class);
        when(empty.claim(List.of("payment.completed"))).thenReturn(Optional.empty());
        doAnswer(call -> {
                    ((Runnable) call.getArgument(0)).run();
                    return null;
                })
                .when(empty)
                .withoutTransaction(any());
        new TaskDispatcher(empty, properties(), List.of(handler(event -> {})), null).execute();
        verify(empty, times(1)).claim(List.of("payment.completed"));
        JdbcTaskRepository repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    ((Runnable) call.getArgument(0)).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var claim = claim(null);
        when(repository.claim(List.of("payment.completed"))).thenReturn(Optional.of(claim));
        TaskProperties properties = properties();
        properties.setBatchSize(5);
        InterruptedException interrupted = new InterruptedException("synthetic interruption");
        TaskDispatcher dispatcher = new TaskDispatcher(
                repository,
                properties,
                List.of(handler(event -> {
                    throw interrupted;
                })),
                null);
        dispatcher.execute();
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        verify(repository, times(1)).claim(List.of("payment.completed"));
        verify(repository).fail(claim, interrupted);
        dispatcher.execute();
    }

    @Test
    void startsImmediatelyAndBoundsAutomaticDrainWithoutExpandingManualDelivery() throws Exception {
        var settings = properties();
        settings.setPollInterval(Duration.ofMinutes(10));
        settings.setMaxBatchesPerPoll(3);
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    call.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        when(repository.claim(List.of("payment.completed"))).thenReturn(Optional.of(claim(null)));
        var completed = new CountDownLatch(4);
        when(repository.complete(any())).thenAnswer(call -> {
            completed.countDown();
            return true;
        });
        try (var dispatcher = new TaskDispatcher(repository, settings, List.of(handler(event -> {})), null)) {
            dispatcher.execute();
            verify(repository).complete(any());
            assertThat(dispatcher.consumeActivity()).isTrue();
            assertThat(dispatcher.consumeActivity()).isFalse();
            var worker = new TaskWorker(dispatcher, settings);
            try {
                worker.start();
                assertThat(completed.await(3, TimeUnit.SECONDS)).isTrue();
            } finally {
                worker.stop();
            }
            verify(repository, times(4)).claim(List.of("payment.completed"));
        }
    }

    @Test
    void pollerSurvivesDispatchFailureAndSupportsIdempotentLifecycle() throws Exception {
        TaskDispatcher dispatcher = mock(TaskDispatcher.class);
        when(dispatcher.hasHandlers()).thenReturn(true);
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch recovered = new CountDownLatch(1);
        doAnswer(invocation -> {
                    if (attempts.incrementAndGet() == 1) {
                        throw new IllegalStateException("synthetic polling failure");
                    }
                    recovered.countDown();
                    return null;
                })
                .when(dispatcher)
                .poll();
        TaskProperties properties = properties();
        properties.setPollInterval(Duration.ofMillis(10));
        TaskWorker worker = new TaskWorker(dispatcher, properties);
        assertThat(worker.isRunning()).isFalse();
        assertThat(worker.isAutoStartup()).isTrue();
        worker.stop();
        try {
            worker.start();
            worker.start();
            assertThat(worker.isRunning()).isTrue();
            assertThat(recovered.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(attempts.get()).isGreaterThanOrEqualTo(2);
        } finally {
            worker.stop();
        }
        assertThat(worker.isRunning()).isFalse();
        worker.stop();
        properties.setWorkerEnabled(false);
        assertThat(worker.isAutoStartup()).isFalse();
    }

    @Test
    void workerDispatchesWithoutBindingDeploymentContext() throws Exception {
        JdbcTaskRepository repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    ((Runnable) call.getArgument(0)).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var claim = claim(null);
        when(repository.claim(List.of("payment.completed")))
                .thenReturn(Optional.of(claim))
                .thenReturn(Optional.empty());
        when(repository.complete(claim)).thenReturn(true);
        CountDownLatch handled = new CountDownLatch(1);
        TaskHandler handler = handler(event -> handled.countDown());
        TaskProperties properties = properties();
        properties.setPollInterval(Duration.ofMillis(10));
        TaskWorker worker =
                new TaskWorker(new TaskDispatcher(repository, properties, List.of(handler), null), properties);
        try {
            worker.start();
            assertThat(handled.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(ContextHolder.isBound()).isFalse();
        } finally {
            worker.stop();
        }
    }

    @Test
    void idlePollIntervalDelaysOnlyWakeUpsAfterTheFirstPoll() throws Exception {
        TaskDispatcher dispatcher = mock(TaskDispatcher.class);
        when(dispatcher.hasHandlers()).thenReturn(true);
        when(dispatcher.consumeActivity()).thenReturn(false);
        var polls = new CountDownLatch(2);
        doAnswer(invocation -> {
                    polls.countDown();
                    return null;
                })
                .when(dispatcher)
                .poll();
        TaskProperties settings = properties();
        settings.setPollInterval(Duration.ofMillis(10));
        settings.setIdlePollInterval(Duration.ofSeconds(30));
        var worker = new TaskWorker(dispatcher, settings);
        try {
            worker.start();
            assertThat(polls.await(3, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(100);
            verify(dispatcher, times(2)).poll();
        } finally {
            worker.stop();
        }
    }

    @Test
    void pollWithoutHandlersAndResumeAfterCloseDoNotTouchRepository() {
        var repository = mock(JdbcTaskRepository.class);
        var dispatcher = new TaskDispatcher(repository, properties(), List.of(), null);
        dispatcher.poll();
        dispatcher.close();
        dispatcher.resume();
        dispatcher.poll();
        verifyNoInteractions(repository);
    }

    @Test
    void pollSkipsRecoveryWhenCallerIsInterrupted() {
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    call.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var dispatcher = new TaskDispatcher(repository, properties(), List.of(handler(event -> {})), null);
        Thread.currentThread().interrupt();
        try {
            dispatcher.poll();
        } finally {
            Thread.interrupted();
        }
        verify(repository, never()).recoverExpired(any());
    }

    @Test
    void executeAfterStopSkipsRecoveryAndClaims() {
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    call.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        try (var dispatcher = new TaskDispatcher(repository, properties(), List.of(handler(event -> {})), null)) {
            dispatcher.stop();
            dispatcher.execute();
        }
        verify(repository, never()).recoverExpired(any());
        verify(repository, never()).claim(any());
    }

    @Test
    void completionFailureIsRetriedThroughRepositoryFailure() {
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    call.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        var claim = claim("trace");
        when(repository.claim(List.of("payment.completed"))).thenReturn(Optional.of(claim));
        var failure = new IllegalStateException("synthetic completion failure");
        when(repository.complete(claim)).thenThrow(failure);
        when(repository.fail(claim, failure)).thenReturn(true);
        new TaskDispatcher(repository, properties(), List.of(handler(event -> {})), null).execute();
        verify(repository).fail(claim, failure);
    }

    @Test
    void batchFailureIsLoggedAndPropagatedFromManualExecution() {
        var repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    call.<Runnable>getArgument(0).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        when(repository.claim(List.of("payment.completed")))
                .thenThrow(new IllegalStateException("synthetic claim failure"));
        var dispatcher = new TaskDispatcher(repository, properties(), List.of(handler(event -> {})), null);
        assertThatThrownBy(dispatcher::execute)
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
    }

    @FunctionalInterface
    private interface HandlerAction {
        void handle(TaskExecution event) throws Exception;
    }
}
