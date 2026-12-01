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
package io.github.loadup.components.globalunique;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.loadup.components.database.id.IdGenerator;
import io.github.loadup.components.database.jdbc.JdbcDialect;
import io.github.loadup.components.testcontainers.annotation.ContainerType;
import io.github.loadup.components.testcontainers.annotation.EnableTestContainers;
import java.time.Clock;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(
        classes = {TestApplication.class, GlobalUniqueMysqlIT.IdConfiguration.class},
        properties = {
            "spring.flyway.enabled=false",
            "spring.flyway.enabled=false",
            "loadup.database.schema=testdb",
            "loadup.database.sequence.enabled=false",
            "loadup.global-unique.table-prefix=ops_"
        })
@EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
class GlobalUniqueMysqlIT {
    @BeforeAll
    static void createSchema(@Autowired DataSource source, @Autowired GlobalUniqueProperties properties) {
        new ResourceDatabasePopulator(GlobalUniqueSchema.initialScript(properties, JdbcDialect.MYSQL)).execute(source);
    }

    @Test
    void duplicateUsesCurrentDataAndLeavesTheBusinessTransactionUsable(
            @Autowired GlobalUniqueTemplate template, @Autowired PlatformTransactionManager manager) {
        var transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var concurrent = new TransactionTemplate(manager);
        concurrent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        transaction.executeWithoutResult(status -> {
            assertThat(template.find("ORDER", "Invoice")).isEmpty();
            concurrent.executeWithoutResult(
                    other -> assertThat(template.claim("ORDER", "Invoice")).isTrue());
            assertThat(template.claim("ORDER", "Invoice")).isFalse();
            assertThat(template.claim("ORDER", "invoice")).isTrue();
            status.setRollbackOnly();
        });
        assertThat(template.find("ORDER", "Invoice")).isPresent();
        assertThat(template.claim("ORDER", "invoice")).isTrue();
    }

    @Test
    void idCollisionsAndDeletedClaimsRemainErrors(
            @Autowired JdbcTemplate jdbc, @Autowired Clock clock, @Autowired GlobalUniqueProperties properties) {
        var template = new DefaultGlobalUniqueTemplate(jdbc, () -> "fixed-id", clock, properties);
        var otherId = new DefaultGlobalUniqueTemplate(jdbc, () -> "other-id", clock, properties);

        assertThat(template.claim("ORDER", "reserved")).isTrue();
        assertThatThrownBy(() -> template.claim("ORDER", "other")).isInstanceOf(DuplicateKeyException.class);
        jdbc.update("UPDATE ops_global_unique SET deleted = TRUE WHERE id = ?", "fixed-id");
        assertThat(otherId.find("ORDER", "reserved")).isEmpty();
        assertThatThrownBy(() -> otherId.claim("ORDER", "reserved")).isInstanceOf(DuplicateKeyException.class);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class IdConfiguration {
        @Bean
        IdGenerator globalUniqueTestIdGenerator() {
            return () -> UUID.randomUUID().toString();
        }
    }
}
