/*
 * Copyright (C) 2025-2026 LoadUp Cloud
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
package io.github.loadup.components.scheduler;

import io.github.loadup.commons.enums.CommonResultCodeEnum;
import io.github.loadup.commons.error.CommonException;
import io.github.loadup.commons.log.DigestLog;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.context.SmartLifecycle;

/**
 * Application-facing entry point that binds registered tasks to a single {@link SchedulerProvider}.
 *
 * <p>Lifecycle is driven by {@link SmartLifecycle}: the provider is started once all schedules are
 * validated and stopped on context shutdown. Firings for the same task are dropped while a
 * previous run is still active, so at most one execution per task is in flight per instance.
 */
public final class SchedulerTemplate implements SmartLifecycle {
    private final ObservationRegistry observations;
    private final SchedulerProvider provider;
    private final Map<String, ScheduledTask> tasks;
    private final List<TaskSchedule> schedules;
    private final Set<String> scheduledNames;
    private final Map<String, AtomicBoolean> active = new ConcurrentHashMap<>();
    private volatile boolean running;

    /**
     * Creates a template that only runs schedules supplied by the {@link SchedulerProvider}.
     *
     * @param provider scheduler binder to start
     * @param tasks task beans keyed by {@link ScheduledTask#name()}
     */
    public SchedulerTemplate(SchedulerProvider provider, List<ScheduledTask> tasks) {
        this(provider, tasks, List.of());
    }

    /**
     * Creates a template with explicit schedules that take precedence over task defaults.
     *
     * @param provider scheduler binder to start
     * @param tasks task beans keyed by {@link ScheduledTask#name()}
     * @param schedules configured schedules; defaults from {@link ScheduledTask#defaultCron()} fill
     *     tasks without an explicit entry
     * @throws IllegalArgumentException when a schedule names an unknown task or a task is
     *     configured twice
     * @throws CommonException when a task name is invalid or duplicated
     */
    public SchedulerTemplate(SchedulerProvider provider, List<ScheduledTask> tasks, List<TaskSchedule> schedules) {
        this(provider, tasks, schedules, ObservationRegistry.NOOP);
    }

    /** Creates a scheduler with explicit observation support. */
    public SchedulerTemplate(
            SchedulerProvider provider,
            List<ScheduledTask> tasks,
            List<TaskSchedule> schedules,
            ObservationRegistry observations) {
        this.observations = observations;
        this.provider = provider;
        var registry = new LinkedHashMap<String, ScheduledTask>();
        for (var task : tasks) {
            String name = task.name();
            if (!TaskSchedule.isValidName(name) || registry.putIfAbsent(name, task) != null) {
                throw new CommonException(CommonResultCodeEnum.PARAM_ILLEGAL);
            }
        }
        this.tasks = Collections.unmodifiableMap(registry);
        var definitions = new LinkedHashMap<String, TaskSchedule>();
        for (var schedule : schedules) {
            if (!registry.containsKey(schedule.name())) {
                throw new IllegalArgumentException("No ScheduledTask bean for '" + schedule.name() + "'");
            }
            if (definitions.putIfAbsent(schedule.name(), schedule) != null) {
                throw new IllegalArgumentException("Duplicate scheduler configuration for '" + schedule.name() + "'");
            }
        }
        registry.forEach((name, task) -> {
            if (!definitions.containsKey(name)) {
                String cron = task.defaultCron();
                if (cron != null) {
                    definitions.put(name, new TaskSchedule(name, cron));
                }
            }
        });
        this.schedules = List.copyOf(definitions.values());
        scheduledNames = Set.copyOf(definitions.keySet());
    }

    /**
     * Returns the registered task names in registration order.
     *
     * @return an unmodifiable view of the registered task names
     */
    public Set<String> taskNames() {
        return tasks.keySet();
    }

    /**
     * Runs the named task immediately, skipping the call when a previous run is still active.
     *
     * @param name name of the task to run
     * @throws CommonException when no task is registered under {@code name}
     * @throws Exception when the task itself fails; the guard is always released afterwards
     */
    public void trigger(String name) throws Exception {
        var task = tasks.get(name);
        if (task == null) {
            throw new CommonException(CommonResultCodeEnum.NOT_FOUND);
        }
        var guard = active.computeIfAbsent(name, ignored -> new AtomicBoolean());
        var observation = Observation.start("loadup.scheduler.execute", observations);
        try (var scope = observation.openScope();
                var log = DigestLog.open(SchedulerTemplate.class, "scheduler", "EXECUTE")) {
            log.field("taskName", name)
                    .field("provider", provider.getClass().getSimpleName())
                    .field("executionId", java.util.UUID.randomUUID());
            if (!guard.compareAndSet(false, true)) {
                log.result("SKIPPED", "OVERLAP_SKIPPED");
                return;
            }
            try {
                task.execute();
                log.success();
            } catch (Exception | Error failure) {
                observation.error(new IllegalStateException(failure.getClass().getSimpleName()));
                log.field("exceptionType", failure.getClass().getSimpleName());
                throw failure;
            } finally {
                guard.set(false);
            }
        } finally {
            observation.stop();
        }
    }

    @Override
    public synchronized void start() {
        if (!running) {
            provider.start(schedules, name -> {
                if (name == null || !scheduledNames.contains(name)) {
                    throw new CommonException(CommonResultCodeEnum.NOT_FOUND);
                }
                trigger(name);
            });
            running = true;
        }
    }

    @Override
    public synchronized void stop() {
        if (running) {
            provider.stop();
            running = false;
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
