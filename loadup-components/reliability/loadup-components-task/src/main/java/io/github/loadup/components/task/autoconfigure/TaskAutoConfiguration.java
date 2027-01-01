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
package io.github.loadup.components.task.autoconfigure;

import io.github.loadup.components.database.id.IdGenerator;
import io.github.loadup.components.scheduler.ScheduledTask;
import io.github.loadup.components.scheduler.SchedulerProvider;
import io.github.loadup.components.task.JdbcTaskRepository;
import io.github.loadup.components.task.TaskDispatcher;
import io.github.loadup.components.task.TaskHandler;
import io.github.loadup.components.task.TaskProperties;
import io.github.loadup.components.task.TaskWorker;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnSingleCandidate;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;

@AutoConfiguration(
        afterName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
            "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration",
            "io.github.loadup.components.database.autoconfigure.JdbcTransactionAutoConfiguration",
            "io.github.loadup.components.database.autoconfigure.IdGeneratorAutoConfiguration"
        })
@ConditionalOnSingleCandidate(DataSource.class)
@ConditionalOnProperty(prefix = "loadup.task", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(TaskProperties.class)
/** Auto-configures task storage, dispatch and workers. */
public class TaskAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public JdbcTaskRepository taskTemplate(
            DataSource source,
            PlatformTransactionManager manager,
            TaskProperties properties,
            IdGenerator ids,
            ObjectProvider<ObservationRegistry> observations) {
        return new JdbcTaskRepository(
                source, manager, properties, ids, observations.getIfAvailable(() -> ObservationRegistry.NOOP));
    }

    @Bean
    @ConditionalOnMissingBean
    public TaskDispatcher taskDispatcher(
            JdbcTaskRepository repository,
            TaskProperties properties,
            List<TaskHandler> handlers,
            ObjectProvider<MeterRegistry> metrics,
            ObjectProvider<ObservationRegistry> observations) {
        MeterRegistry registry = metrics.getIfAvailable();
        if (registry != null) {
            registry.gauge("loadup.task.pending", repository, JdbcTaskRepository::pendingCount);
            registry.gauge("loadup.task.failed", repository, JdbcTaskRepository::failedCount);
            registry.gauge("loadup.task.oldest.age", repository, JdbcTaskRepository::oldestPendingSeconds);
            handlers.stream()
                    .map(TaskHandler::taskType)
                    .filter(type -> type != null && !type.isBlank())
                    .distinct()
                    .sorted()
                    .forEach(type -> {
                        Tags tags = Tags.of("task_type", type);
                        registry.gauge("loadup.task.type.pending", tags, repository, r -> r.pendingCount(type));
                        registry.gauge("loadup.task.type.failed", tags, repository, r -> r.failedCount(type));
                        registry.gauge(
                                "loadup.task.type.oldest.age", tags, repository, r -> r.oldestPendingSeconds(type));
                    });
        }
        return new TaskDispatcher(
                repository,
                properties,
                handlers,
                registry,
                observations.getIfAvailable(() -> ObservationRegistry.NOOP));
    }

    @Bean
    @ConditionalOnMissingBean
    public TaskWorker taskWorker(TaskDispatcher dispatcher, TaskProperties properties) {
        return new TaskWorker(dispatcher, properties);
    }

    @Bean
    @ConditionalOnProperty(prefix = "loadup.task", name = "trigger", havingValue = "scheduler")
    public ScheduledTask taskQueueScanner(
            TaskDispatcher dispatcher, TaskProperties properties, ObjectProvider<SchedulerProvider> providers) {
        if (!properties.isWorkerEnabled() || !dispatcher.hasHandlers()) {
            return null;
        }
        if (providers.getIfAvailable() == null) {
            throw new IllegalStateException("loadup.task.trigger=scheduler requires a Scheduler binder");
        }
        return new ScheduledTask() {
            @Override
            public String name() {
                return "loadup-task-scan";
            }

            @Override
            public String defaultCron() {
                return "0 * * * * ?";
            }

            @Override
            public void execute() {
                dispatcher.poll();
            }
        };
    }
}
