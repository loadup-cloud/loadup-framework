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
package io.github.loadup.components.database.flyway;

import io.github.loadup.commons.log.LogUtil;
import io.github.loadup.components.database.config.DatabaseProperties;
import java.nio.charset.Charset;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = FlywayAutoConfiguration.class)
@ConditionalOnClass(Flyway.class)
@ConditionalOnProperty(prefix = "loadup.flyway", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties({FlywayProperties.class, DatabaseProperties.class})
public class LoadUpFlywayAutoConfiguration {

    /**
     * Create the Flyway bean with LoadUp-specific configuration.
     *
     * <p>Registered before Spring Boot's own {@link FlywayAutoConfiguration} so our configuration
     * takes precedence via {@link ConditionalOnMissingBean}.
     *
     * @param dataSource the primary DataSource
     * @param properties LoadUp Flyway properties
     * @param databaseProperties LoadUp database properties, including the single configured schema
     * @return configured Flyway instance
     */
    @Bean
    @ConditionalOnMissingBean
    public Flyway flyway(DataSource dataSource, FlywayProperties properties, DatabaseProperties databaseProperties) {
        LogUtil.info(LoadUpFlywayAutoConfiguration.class, ">>> [FLYWAY] Configuring Flyway with LoadUp properties");

        FluentConfiguration config = Flyway.configure().dataSource(dataSource);
        String schema = databaseProperties.getSchema();
        config.defaultSchema(schema);
        config.schemas(schema);
        LogUtil.info(LoadUpFlywayAutoConfiguration.class, ">>> [FLYWAY] Default schema: {}", schema);

        // Migration locations
        if (properties.getLocations() != null && properties.getLocations().length > 0) {
            config.locations(resolveLocations(dataSource, properties.getLocations()));
            LogUtil.debug(LoadUpFlywayAutoConfiguration.class, ">>> [FLYWAY] Migration locations: {}", (Object)
                    properties.getLocations());
        }

        // Schema history table: isolates independent version sequences sharing one database
        if (properties.getTable() != null && !properties.getTable().isBlank()) {
            config.table(properties.getTable());
            LogUtil.info(
                    LoadUpFlywayAutoConfiguration.class,
                    ">>> [FLYWAY] Schema history table: {}",
                    properties.getTable());
        }

        // Baseline configuration
        config.baselineOnMigrate(properties.isBaselineOnMigrate());
        if (properties.getBaselineVersion() != null) {
            config.baselineVersion(properties.getBaselineVersion());
        }
        if (properties.getBaselineDescription() != null) {
            config.baselineDescription(properties.getBaselineDescription());
        }

        // Validation
        config.validateOnMigrate(properties.isValidateOnMigrate());

        // Out-of-order migrations: module migrations share one history table but are versioned
        // independently, so a later-added script may carry a lower version than the latest applied.
        config.outOfOrder(properties.isOutOfOrder());

        // Clean disabled (always true in production)
        config.cleanDisabled(properties.isCleanDisabled());

        // Encoding
        if (properties.getEncoding() != null) {
            config.encoding(Charset.forName(properties.getEncoding()));
        }

        // Placeholders
        if (properties.getPlaceholders() != null
                && !properties.getPlaceholders().isEmpty()) {
            config.placeholders(properties.getPlaceholders());
        }
        config.placeholderReplacement(properties.isPlaceholderReplacement());
        if (properties.getPlaceholderPrefix() != null) {
            config.placeholderPrefix(properties.getPlaceholderPrefix());
        }
        if (properties.getPlaceholderSuffix() != null) {
            config.placeholderSuffix(properties.getPlaceholderSuffix());
        }

        // Init SQLs — applied via statement-scoped callback on connect
        if (properties.getInitSqls() != null && properties.getInitSqls().length > 0) {
            var callbacks = new ArrayList<Callback>();
            for (String sql : properties.getInitSqls()) {
                if (sql != null && !sql.isBlank()) {
                    callbacks.add(new StatementInitCallback(sql));
                }
            }
            config.callbacks(callbacks.toArray(Callback[]::new));
        }

        // Target version
        if (properties.getTarget() != null) {
            config.target(MigrationVersion.fromVersion(properties.getTarget()));
        }

        Flyway flyway = config.load();
        LogUtil.info(LoadUpFlywayAutoConfiguration.class, ">>> [FLYWAY] Flyway instance configured successfully");
        return flyway;
    }

    /**
     * Registers the migration initializer explicitly.
     *
     * <p>On Spring Boot 4 the whole {@code FlywayConfiguration} (including the migration initializer)
     * is skipped when a custom {@link Flyway} bean already exists. Re-registering the initializer
     * here restores the Boot 3 behavior so migrations run automatically.
     *
     * @param flyway the configured Flyway instance
     * @param migrationStrategy the LoadUp migration strategy
     * @return the migration initializer
     */
    @Bean
    @ConditionalOnMissingBean
    public FlywayMigrationInitializer flywayMigrationInitializer(
            Flyway flyway, FlywayMigrationStrategy migrationStrategy) {
        return new FlywayMigrationInitializer(flyway, migrationStrategy);
    }

    private static String[] resolveLocations(DataSource source, String[] locations) {
        if (Arrays.stream(locations).noneMatch(location -> location.contains("{vendor}"))) {
            return locations;
        }
        try (var connection = source.getConnection()) {
            var vendor = connection.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
            return Arrays.stream(locations)
                    .map(location -> location.replace("{vendor}", vendor))
                    .toArray(String[]::new);
        } catch (SQLException failure) {
            throw new IllegalStateException("Cannot resolve Flyway migration vendor", failure);
        }
    }

    /**
     * Provide a migration strategy that respects the {@code migrate-at-start} property.
     *
     * <p>When enabled, migrations run on application startup. When disabled, the Flyway bean is
     * created but no automatic migration occurs — useful for environments where migrations are run
     * manually or by an external process.
     *
     * @param properties LoadUp Flyway properties
     * @return FlywayMigrationStrategy
     */
    @Bean
    @ConditionalOnMissingBean
    public FlywayMigrationStrategy loadupFlywayMigrationStrategy(FlywayProperties properties) {
        return flyway -> {
            if (properties.isMigrateAtStart()) {
                LogUtil.info(
                        LoadUpFlywayAutoConfiguration.class,
                        ">>> [FLYWAY] Starting migration (migrate-at-start: true)");
                int applied = flyway.migrate().migrationsExecuted;
                LogUtil.info(
                        LoadUpFlywayAutoConfiguration.class,
                        ">>> [FLYWAY] Migration completed. {} migrations executed",
                        applied);
            } else {
                LogUtil.info(
                        LoadUpFlywayAutoConfiguration.class,
                        ">>> [FLYWAY] migrate-at-start is disabled — skipping automatic migration");
            }
        };
    }
}
