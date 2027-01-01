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
package io.github.loadup.components.asyncresult.redis.autoconfigure;

import io.github.loadup.components.asyncresult.AsyncResultProperties;
import io.github.loadup.components.asyncresult.AsyncResultProvider;
import io.github.loadup.components.asyncresult.redis.RedisAsyncResultProvider;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        afterName = {
            "org.redisson.spring.starter.RedissonAutoConfigurationV2",
            "org.redisson.spring.starter.RedissonAutoConfiguration"
        })
@EnableConfigurationProperties(AsyncResultProperties.class)
@ConditionalOnProperty(prefix = "loadup.components.async-result", name = "binder-type", havingValue = "redis")
/** Auto-configures the Redis asynchronous result binder. */
public class RedisAsyncResultAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(AsyncResultProvider.class)
    @ConditionalOnProperty(prefix = "loadup.components.async-result", name = "enabled", havingValue = "true")
    public AsyncResultProvider redisAsyncResultProvider(RedissonClient client, AsyncResultProperties properties) {
        return new RedisAsyncResultProvider(client, properties.namespace());
    }
}
