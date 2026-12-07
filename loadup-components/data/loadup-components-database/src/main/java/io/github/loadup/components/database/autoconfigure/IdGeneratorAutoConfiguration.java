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
package io.github.loadup.components.database.autoconfigure;

import io.github.loadup.components.database.config.BusinessIdProperties;
import io.github.loadup.components.database.id.BusinessIdCommand;
import io.github.loadup.components.database.id.BusinessIdFormatter;
import io.github.loadup.components.database.id.BusinessIdGenerator;
import io.github.loadup.components.database.id.IdGenerator;
import io.github.loadup.components.database.sequence.Sequence;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Auto-configuration for the default {@link BusinessIdGenerator} and its formatter.
 *
 * <p>The generator is only created when a {@link Sequence} bean is available, so deployments that
 * disable sequence support must supply their own {@link IdGenerator}.
 */
@AutoConfiguration(after = SequenceAutoConfiguration.class)
@EnableConfigurationProperties(BusinessIdProperties.class)
public class IdGeneratorAutoConfiguration {

    /**
     * Creates the business ID generator using the configured default segments.
     *
     * @param sequence the sequence backing the incrementing part of each ID
     * @param clock the clock used for the time part of each ID
     * @param properties the configured default segment values
     * @param formatter the formatter that renders the assembled ID
     * @return a generator wired to the supplied sequence and defaults
     */
    @Bean
    @ConditionalOnBean(Sequence.class)
    @ConditionalOnMissingBean(IdGenerator.class)
    public BusinessIdGenerator businessIdGenerator(
            Sequence sequence, Clock clock, BusinessIdProperties properties, BusinessIdFormatter formatter) {
        BusinessIdCommand defaults = new BusinessIdCommand(
                properties.dataVersion(),
                properties.systemVersion(),
                properties.eventCode(),
                properties.extensionCode(),
                properties.siteId(),
                properties.shard());
        return new BusinessIdGenerator(sequence, clock, formatter, defaults);
    }

    /**
     * Creates the stateless formatter shared by all generated business IDs.
     *
     * @return the default business ID formatter
     */
    @Bean
    @ConditionalOnMissingBean
    public BusinessIdFormatter businessIdFormatter() {
        return new BusinessIdFormatter();
    }
}
