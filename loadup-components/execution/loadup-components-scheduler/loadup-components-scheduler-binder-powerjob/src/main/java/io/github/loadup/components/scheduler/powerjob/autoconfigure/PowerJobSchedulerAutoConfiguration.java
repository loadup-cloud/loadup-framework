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
package io.github.loadup.components.scheduler.powerjob.autoconfigure;

import io.github.loadup.components.scheduler.autoconfigure.SchedulerAutoConfiguration;
import io.github.loadup.components.scheduler.powerjob.PowerJobSchedulerProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import tech.powerjob.client.PowerJobClient;

@AutoConfiguration(before = SchedulerAutoConfiguration.class)
@ConditionalOnProperty(prefix = "loadup.scheduler", name = "binder-type", havingValue = "powerjob")
/** Auto-configures the PowerJob scheduler binder. */
public class PowerJobSchedulerAutoConfiguration {
    @Bean(name = PowerJobSchedulerProvider.PROCESSOR_NAME)
    @ConditionalOnMissingBean
    public PowerJobSchedulerProvider powerJobSchedulerProvider(PowerJobClient client) {
        return new PowerJobSchedulerProvider(client);
    }
}
