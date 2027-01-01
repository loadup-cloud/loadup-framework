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
package io.github.loadup.components.database.flyway.autoconfigure;

import io.github.loadup.components.database.config.DatabaseProperties;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = FlywayAutoConfiguration.class)
@ConditionalOnClass(Flyway.class)
@ConditionalOnProperty(prefix = "spring.flyway", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(DatabaseProperties.class)
/** Auto-configures LoadUp Flyway catalog and schema handling. */
public class LoadUpFlywayAutoConfiguration {

    @Bean
    public FlywayConfigurationCustomizer loadUpFlywaySchemaCustomizer(DatabaseProperties properties) {
        return configuration -> {
            String schema = properties.getSchema();
            configuration.defaultSchema(schema).schemas(schema);

            // Spring Boot's recursive default would include both dialects from LoadUp dependencies.
            var locations = configuration.getLocations();
            if (locations.length == 1 && "classpath:db/migration".equals(locations[0].getDescriptor())) {
                configuration.locations("classpath:db/migration/common");
            }
        };
    }

    /** Spring Boot supplies its own initializer when it creates the Flyway bean. */
    @Bean
    @ConditionalOnBean(Flyway.class)
    @ConditionalOnMissingBean
    public FlywayMigrationInitializer customFlywayInitializer(
            Flyway flyway, ObjectProvider<FlywayMigrationStrategy> migrationStrategy) {
        return new FlywayMigrationInitializer(flyway, migrationStrategy.getIfAvailable());
    }
}
