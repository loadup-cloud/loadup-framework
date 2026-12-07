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
package io.github.loadup.components.configcenter.apollo.autoconfigure;

import com.ctrip.framework.apollo.ConfigService;
import io.github.loadup.components.configcenter.ConfigCenterProvider;
import io.github.loadup.components.configcenter.apollo.ApolloConfigCenterProperties;
import io.github.loadup.components.configcenter.apollo.ApolloConfigCenterProvider;
import io.github.loadup.components.configcenter.autoconfigure.ConfigCenterAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = ConfigCenterAutoConfiguration.class)
@ConditionalOnClass(ConfigService.class)
@ConditionalOnProperty(prefix = "loadup.configcenter", name = "binder-type", havingValue = "apollo")
@EnableConfigurationProperties(ApolloConfigCenterProperties.class)
/** Auto-configures the Apollo config center binder. */
public class ApolloConfigCenterAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(ConfigCenterProvider.class)
    public ApolloConfigCenterProvider apolloConfigCenterProvider(ApolloConfigCenterProperties config) {
        return new ApolloConfigCenterProvider(config);
    }
}
