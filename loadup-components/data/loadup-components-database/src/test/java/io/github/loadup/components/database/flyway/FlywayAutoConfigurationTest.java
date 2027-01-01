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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.loadup.components.database.flyway.autoconfigure.LoadUpFlywayAutoConfiguration;
import java.nio.charset.StandardCharsets;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.Location;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class FlywayAutoConfigurationTest {
    private final DataSource dataSource = mock(DataSource.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(
                    AutoConfigurations.of(LoadUpFlywayAutoConfiguration.class, FlywayAutoConfiguration.class))
            .withBean(DataSource.class, () -> dataSource)
            .withPropertyValues("loadup.database.schema=ledger");

    private final ApplicationContextRunner configurationRunner =
            runner.withBean(FlywayMigrationStrategy.class, () -> flyway -> {});

    @Test
    void defaultsCreateSafeConfigurationWithoutOpeningDatabaseConnection() {
        configurationRunner.run(context -> {
            assertThat(context).hasSingleBean(Flyway.class).hasSingleBean(FlywayMigrationInitializer.class);
            var config = context.getBean(Flyway.class).getConfiguration();
            assertThat(config.getDataSource()).isSameAs(dataSource);
            assertThat(config.getLocations())
                    .extracting(Location::getDescriptor)
                    .containsExactly("classpath:db/migration/common");
            assertThat(config.getTable()).isEqualTo("flyway_schema_history");
            assertThat(config.isBaselineOnMigrate()).isFalse();
            assertThat(config.getBaselineVersion()).isEqualTo(MigrationVersion.fromVersion("1"));
            assertThat(config.getDefaultSchema()).isEqualTo("ledger");
            assertThat(config.getSchemas()).containsExactly("ledger");
            assertThat(config.isValidateOnMigrate()).isTrue();
            assertThat(config.isOutOfOrder()).isFalse();
            assertThat(config.isCleanDisabled()).isTrue();
            assertThat(config.getEncoding()).isEqualTo(StandardCharsets.UTF_8);
            assertThat(config.isPlaceholderReplacement()).isTrue();
            assertThat(config.getPlaceholders()).isEmpty();
            assertThat(config.getPlaceholderPrefix()).isEqualTo("${");
            assertThat(config.getPlaceholderSuffix()).isEqualTo("}");
            assertThat(config.getCallbacks()).isEmpty();
            verifyNoInteractions(dataSource);
        });
    }

    @Test
    void usesTheSingleConfiguredSchema() {
        configurationRunner
                .withPropertyValues("loadup.database.schema=customer_a_payment")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var config = context.getBean(Flyway.class).getConfiguration();
                    assertThat(config.getDefaultSchema()).isEqualTo("customer_a_payment");
                    assertThat(config.getSchemas()).containsExactly("customer_a_payment");
                    verifyNoInteractions(dataSource);
                });
    }

    @Test
    void bindsOperatorOptionsToActualFlywayConfiguration() {
        configurationRunner
                .withPropertyValues(
                        "spring.flyway.locations=classpath:db/one,classpath:db/two",
                        "spring.flyway.table=component_history",
                        "spring.flyway.baseline-on-migrate=false",
                        "spring.flyway.baseline-version=3",
                        "spring.flyway.baseline-description=Existing schema",
                        "spring.flyway.validate-on-migrate=false",
                        "spring.flyway.out-of-order=false",
                        "spring.flyway.clean-disabled=false",
                        "spring.flyway.encoding=ISO-8859-1",
                        "spring.flyway.placeholders.tenant=synthetic_tenant",
                        "spring.flyway.placeholder-prefix=@{",
                        "spring.flyway.placeholder-suffix=}",
                        "spring.flyway.placeholder-replacement=false",
                        "spring.flyway.init-sqls[0]=SET @loadup_test = 1",
                        "spring.flyway.target=9")
                .run(context -> {
                    var config = context.getBean(Flyway.class).getConfiguration();
                    assertThat(config.getLocations())
                            .extracting(Location::getDescriptor)
                            .containsExactly("classpath:db/one", "classpath:db/two");
                    assertThat(config.getTable()).isEqualTo("component_history");
                    assertThat(config.isBaselineOnMigrate()).isFalse();
                    assertThat(config.getBaselineVersion()).isEqualTo(MigrationVersion.fromVersion("3"));
                    assertThat(config.getBaselineDescription()).isEqualTo("Existing schema");
                    assertThat(config.isValidateOnMigrate()).isFalse();
                    assertThat(config.isOutOfOrder()).isFalse();
                    assertThat(config.isCleanDisabled()).isFalse();
                    assertThat(config.getEncoding()).isEqualTo(StandardCharsets.ISO_8859_1);
                    assertThat(config.getPlaceholders()).containsEntry("tenant", "synthetic_tenant");
                    assertThat(config.getPlaceholderPrefix()).isEqualTo("@{");
                    assertThat(config.getPlaceholderSuffix()).isEqualTo("}");
                    assertThat(config.isPlaceholderReplacement()).isFalse();
                    assertThat(config.getInitSql()).isEqualTo("SET @loadup_test = 1");
                    assertThat(config.getTarget()).isEqualTo(MigrationVersion.fromVersion("9"));
                    verifyNoInteractions(dataSource);
                });
    }

    @Test
    void disabledConfigurationExposesNoMigrationBeans() {
        runner.withPropertyValues("spring.flyway.enabled=false").run(context -> {
            assertThat(context)
                    .doesNotHaveBean(Flyway.class)
                    .doesNotHaveBean(FlywayMigrationInitializer.class)
                    .doesNotHaveBean(FlywayMigrationStrategy.class);
            verifyNoInteractions(dataSource);
        });
    }

    @Test
    void customFlywayAndStrategyArePreservedByInitializer() {
        Flyway flyway = mock(Flyway.class);
        FlywayMigrationStrategy strategy = mock(FlywayMigrationStrategy.class);
        runner.withBean(Flyway.class, () -> flyway)
                .withBean(FlywayMigrationStrategy.class, () -> strategy)
                .run(context -> {
                    assertThat(context.getBean(Flyway.class)).isSameAs(flyway);
                    assertThat(context.getBean(FlywayMigrationStrategy.class)).isSameAs(strategy);
                    assertThat(context).hasSingleBean(FlywayMigrationInitializer.class);
                    verify(strategy).migrate(flyway);
                    verifyNoInteractions(dataSource, flyway);
                });
    }

    @Test
    void enabledFlywayInvokesMigrationAndReportsStartupFailure() {
        Flyway flyway = mock(Flyway.class);
        MigrateResult migrated = new MigrateResult();
        migrated.migrationsExecuted = 2;
        when(flyway.migrate()).thenReturn(migrated);
        runner.withBean(Flyway.class, () -> flyway).run(context -> {
            assertThat(context).hasNotFailed();
            verify(flyway).migrate();
        });
        Flyway failed = mock(Flyway.class);
        FlywayException failure = new FlywayException("synthetic migration failure");
        when(failed.migrate()).thenThrow(failure);
        runner.withBean(Flyway.class, () -> failed).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCause(failure);
        });
    }
}
