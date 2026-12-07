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

import java.util.List;

/**
 * SPI implemented by scheduler binders to hand schedules to a concrete engine.
 *
 * <p>Implementations are selected by {@code loadup.scheduler.binder-type} and receive a
 * {@link TaskTrigger} callback instead of invoking tasks directly.
 */
public interface SchedulerProvider {
    /**
     * Apply the validated schedules and route firings back to the application. Implementations must
     * release local resources if startup fails.
     *
     * @param schedules validated schedule definitions to register with the engine
     * @param trigger callback invoked with a task name when the engine fires it
     */
    void start(List<TaskSchedule> schedules, TaskTrigger trigger);

    /** Stops the engine and releases resources registered by {@link #start}. */
    void stop();

    /** Callback through which a binder reports that a scheduled task should run. */
    @FunctionalInterface
    interface TaskTrigger {
        /**
         * Requests one execution of the named task.
         *
         * @param name name of the task to run
         * @throws Exception when the task fails; the binder decides how to report the outcome
         */
        void trigger(String name) throws Exception;
    }
}
