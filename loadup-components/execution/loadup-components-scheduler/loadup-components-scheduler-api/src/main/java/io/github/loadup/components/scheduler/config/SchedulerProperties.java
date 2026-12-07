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
package io.github.loadup.components.scheduler.config;

import io.github.loadup.components.scheduler.TaskSchedule;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for the scheduler component under {@code loadup.scheduler}.
 *
 * @param binderType selector for the scheduler binder; a single matching provider must exist
 * @param tasks declared schedules; never {@code null}, defaults to an empty list
 */
@ConfigurationProperties("loadup.scheduler")
public record SchedulerProperties(String binderType, List<TaskSchedule> tasks) {
    public SchedulerProperties {
        tasks = tasks == null ? List.of() : List.copyOf(tasks);
    }
}
