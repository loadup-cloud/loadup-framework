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
package io.github.loadup.components.database.autoconfigure;

import io.github.loadup.components.database.auditing.ClockDateTimeProvider;
import io.github.loadup.components.runtime.time.autoconfigure.ClockAutoConfiguration;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.data.jdbc.autoconfigure.DataJdbcRepositoriesAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.jdbc.core.mapping.JdbcMappingContext;
import org.springframework.data.jdbc.repository.config.EnableJdbcAuditing;

/** Enables Spring Data JDBC auditing when JDBC mapping infrastructure is present. */
@AutoConfiguration(after = {DataJdbcRepositoriesAutoConfiguration.class, ClockAutoConfiguration.class})
@ConditionalOnBean(JdbcMappingContext.class)
@EnableJdbcAuditing(dateTimeProviderRef = DatabaseAuditingAutoConfiguration.DATE_TIME_PROVIDER_BEAN_NAME)
public class DatabaseAuditingAutoConfiguration {
    static final String DATE_TIME_PROVIDER_BEAN_NAME = "loadupJdbcDateTimeProvider";

    @Bean(DATE_TIME_PROVIDER_BEAN_NAME)
    @ConditionalOnMissingBean(name = DATE_TIME_PROVIDER_BEAN_NAME)
    DateTimeProvider loadupJdbcDateTimeProvider(Clock clock) {
        return new ClockDateTimeProvider(clock);
    }
}
