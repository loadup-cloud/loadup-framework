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
package io.github.loadup.components.scheduler.local.autoconfigure;

import io.github.loadup.components.scheduler.autoconfigure.SchedulerAutoConfiguration;
import io.github.loadup.components.scheduler.local.LocalSchedulerProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/**
 * Auto-configuration for the in-process scheduler binder, active by default when {@code
 * loadup.scheduler.binder-type} is {@code local} or absent.
 */
@AutoConfiguration(before = SchedulerAutoConfiguration.class)
@ConditionalOnProperty(prefix = "loadup.scheduler", name = "binder-type", havingValue = "local", matchIfMissing = true)
public class LocalSchedulerAutoConfiguration {
    /**
     * Registers the local scheduler provider unless the application defines its own.
     *
     * @return the local provider backed by a Spring {@code ThreadPoolTaskScheduler}
     */
    @Bean
    @ConditionalOnMissingBean
    public LocalSchedulerProvider localSchedulerProvider() {
        return new LocalSchedulerProvider();
    }
}
