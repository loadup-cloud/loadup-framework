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
package io.github.loadup.components.scheduler.autoconfigure;

import io.github.loadup.components.scheduler.ScheduledTask;
import io.github.loadup.components.scheduler.SchedulerProvider;
import io.github.loadup.components.scheduler.SchedulerTemplate;
import io.github.loadup.components.scheduler.config.SchedulerProperties;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;

/**
 * Auto-configuration that assembles a {@link SchedulerTemplate} from the single available {@link
 * SchedulerProvider} and the registered {@link ScheduledTask} beans.
 *
 * <p>Activated only when a provider bean, {@code loadup.scheduler.binder-type}, or an explicit
 * schedule is present.
 */
@AutoConfiguration
@EnableConfigurationProperties(SchedulerProperties.class)
@Conditional(SchedulerAutoConfiguration.SchedulerRequested.class)
public class SchedulerAutoConfiguration {
    /**
     * Creates the scheduler template and fails fast when the number of providers does not match
     * the requested binder type.
     *
     * @param providers scheduler providers discovered in the context
     * @param tasks scheduled task beans discovered in the context
     * @param properties scheduler configuration properties
     * @return the configured template
     * @throws IllegalStateException when more than one provider is present
     */
    @Bean
    @ConditionalOnMissingBean
    public SchedulerTemplate schedulerTemplate(
            List<SchedulerProvider> providers,
            List<ScheduledTask> tasks,
            SchedulerProperties properties,
            ObjectProvider<ObservationRegistry> observations) {
        if (providers.size() != 1) {
            throw new IllegalStateException("Expected one scheduler binder for loadup.scheduler.binder-type="
                    + properties.binderType()
                    + ", found "
                    + providers.size());
        }
        return new SchedulerTemplate(
                providers.getFirst(),
                tasks,
                properties.tasks(),
                observations.getIfAvailable(() -> ObservationRegistry.NOOP));
    }

    static class SchedulerRequested extends AnyNestedCondition {
        SchedulerRequested() {
            super(ConfigurationPhase.REGISTER_BEAN);
        }

        @ConditionalOnBean(SchedulerProvider.class)
        static class BinderAvailable {}

        @ConditionalOnProperty("loadup.scheduler.binder-type")
        static class BinderRequested {}

        @ConditionalOnProperty("loadup.scheduler.tasks[0].name")
        static class SchedulesConfigured {}
    }
}
