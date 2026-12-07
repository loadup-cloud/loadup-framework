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

import io.github.loadup.components.database.sequence.DatabaseSequenceRangeAllocator;
import io.github.loadup.components.database.sequence.SegmentSequence;
import io.github.loadup.components.database.sequence.SequenceProperties;
import io.github.loadup.components.database.sequence.SequenceRangeAllocator;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Auto-configuration for database-backed sequence allocation.
 *
 * <p>Active by default when a {@code JdbcTemplate} and a transaction manager are present, and can be
 * turned off through {@code loadup.database.sequence.enabled}.
 */
@AutoConfiguration(
        after = {DatabaseCoreAutoConfiguration.class, JdbcTransactionAutoConfiguration.class},
        afterName = "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration")
@ConditionalOnBean({JdbcTemplate.class, PlatformTransactionManager.class})
@ConditionalOnProperty(
        prefix = "loadup.database.sequence",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
@EnableConfigurationProperties(SequenceProperties.class)
/** Auto-configures segment-based database sequences. */
public class SequenceAutoConfiguration {

    /**
     * Creates the allocator that reserves sequence ranges through JDBC.
     *
     * @param jdbc the template used for range reservation statements
     * @param manager the transaction manager bounding each reservation
     * @param clock the clock stamping reserved ranges
     * @param properties the sequence naming and capacity settings
     * @return the JDBC-backed range allocator
     */
    @Bean
    public SequenceRangeAllocator sequenceRangeAllocator(
            JdbcTemplate jdbc, PlatformTransactionManager manager, Clock clock, SequenceProperties properties) {
        return new DatabaseSequenceRangeAllocator(jdbc, manager, clock, properties);
    }

    /**
     * Creates the segment sequence that serves IDs from in-memory ranges.
     *
     * @param allocator the allocator providing new ranges on demand
     * @param properties the sequence naming and capacity settings
     * @param clock the clock used for range timestamps
     * @param registry optional meter registry receiving sequence metrics
     * @return the sequence, closed with the application context
     */
    @Bean(destroyMethod = "close")
    public SegmentSequence sequence(
            SequenceRangeAllocator allocator,
            SequenceProperties properties,
            Clock clock,
            ObjectProvider<MeterRegistry> registry) {
        return new SegmentSequence(allocator, properties, clock, registry.getIfAvailable());
    }
}
