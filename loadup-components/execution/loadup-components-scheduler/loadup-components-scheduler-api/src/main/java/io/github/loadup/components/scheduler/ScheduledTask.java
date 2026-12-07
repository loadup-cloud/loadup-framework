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

/**
 * A unit of work that can be woken by the scheduler.
 *
 * <p>Implementations are discovered as Spring beans and registered by {@link #name()}. Task
 * execution is expected to be idempotent because binders deliver at-least-once firings.
 */
public interface ScheduledTask {
    /**
     * Returns the unique task name used for scheduling and manual triggering.
     *
     * @return the task name, matching {@code [A-Za-z][A-Za-z0-9_.-]{0,63}}
     */
    String name();

    /**
     * Optional fallback schedule. An explicit schedule for this name takes precedence.
     *
     * @return the default cron expression, or {@code null} when the task only runs when configured
     */
    default String defaultCron() {
        return null;
    }

    /**
     * Executes one run of the task.
     *
     * @throws Exception when the task fails; the scheduler records the failure and does not retry
     */
    void execute() throws Exception;
}
