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
package io.github.loadup.components.database.auditing;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.loadup.components.testcontainers.annotation.ContainerType;
import io.github.loadup.components.testcontainers.annotation.EnableTestContainers;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.jdbc.core.JdbcAggregateTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(
        classes = {JdbcAuditingIT.Application.class, JdbcAuditingIT.ClockConfiguration.class},
        properties = {
            "loadup.database.schema=loadup_auditing_it",
            "loadup.database.sequence.enabled=false",
            "spring.flyway.enabled=false",
            "spring.sql.init.mode=always",
            "spring.sql.init.schema-locations=classpath:db/auditing/pg/init-test-schema.sql"
        })
@ActiveProfiles("test")
@EnableTestContainers(value = ContainerType.POSTGRESQL, reuse = false)
class JdbcAuditingIT {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Autowired
    private MutableClock clock;

    @Autowired
    private JdbcAggregateTemplate aggregates;

    @Autowired
    private AuditingProbeRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aggregateInsertAndUpdateAuditWithTheSharedClock() {
        var createdInstant = Instant.parse("2026-12-17T01:00:00Z");
        clock.set(createdInstant);
        var probe = new AuditingProbeDO();
        probe.setId("probe-template");
        probe.setLabel("created");
        aggregates.insert(probe);

        var createdAt = LocalDateTime.ofInstant(createdInstant, ZONE);
        assertThat(probe.getCreatedAt()).isEqualTo(createdAt);
        assertThat(probe.getUpdatedAt()).isEqualTo(createdAt);

        var updatedInstant = Instant.parse("2026-12-17T02:00:00Z");
        clock.set(updatedInstant);
        probe.setLabel("updated");
        aggregates.update(probe);

        assertThat(probe.getCreatedAt()).isEqualTo(createdAt);
        assertThat(probe.getUpdatedAt()).isEqualTo(LocalDateTime.ofInstant(updatedInstant, ZONE));
        var stored = repository.findById("probe-template").orElseThrow();
        assertThat(stored.getCreatedAt()).isEqualTo(createdAt);
        assertThat(stored.getUpdatedAt()).isEqualTo(LocalDateTime.ofInstant(updatedInstant, ZONE));
    }

    @Test
    void repositorySaveAuditsPreassignedIdsAndKeepsCreationTimeOnUpdate() {
        var createdInstant = Instant.parse("2026-12-17T03:00:00Z");
        clock.set(createdInstant);
        var probe = new AuditingProbeDO();
        probe.setId("probe-repository");
        probe.setLabel("created");
        repository.save(probe);

        var createdAt = LocalDateTime.ofInstant(createdInstant, ZONE);
        assertThat(probe.getCreatedAt()).isEqualTo(createdAt);
        assertThat(probe.getUpdatedAt()).isEqualTo(createdAt);

        var updatedInstant = Instant.parse("2026-12-17T04:00:00Z");
        clock.set(updatedInstant);
        probe.setLabel("updated");
        repository.save(probe);

        assertThat(probe.getCreatedAt()).isEqualTo(createdAt);
        assertThat(probe.getUpdatedAt()).isEqualTo(LocalDateTime.ofInstant(updatedInstant, ZONE));
    }

    @Test
    void bulkSaveUsesPrimaryClockAndReloadedUpdatesCannotRewriteCreationTime() {
        var first = new AuditingProbeDO();
        first.setId("batch-first");
        first.setLabel("first");
        var second = new AuditingProbeDO();
        second.setId("batch-second");
        second.setLabel("second");
        clock.set(Instant.parse("2026-12-18T00:00:00Z"));
        var created = LocalDateTime.now(clock);
        assertThat(first.isNew()).isTrue();
        repository.saveAll(List.of(first, second));

        var loaded = repository.findById(first.getId()).orElseThrow();
        assertThat(loaded.isNew()).isFalse();
        assertThat(loaded.getCreatedAt()).isEqualTo(created);
        assertThat(loaded.getUpdatedAt()).isEqualTo(created);
        loaded.setCreatedAt(created.minusDays(1));
        loaded.setLabel("changed");
        clock.set(Instant.parse("2026-12-18T01:00:00Z"));
        repository.saveAll(List.of(loaded, second));

        for (var id : List.of(first.getId(), second.getId())) {
            var stored = repository.findById(id).orElseThrow();
            assertThat(stored.getCreatedAt()).isEqualTo(created);
            assertThat(stored.getUpdatedAt()).isEqualTo(LocalDateTime.now(clock));
        }
        assertThat(repository.findById(first.getId()).orElseThrow().getLabel()).isEqualTo("changed");
    }

    @Test
    void explicitInsertPreservesSuppliedCreationTimeAndRefreshesModificationTime() {
        clock.set(Instant.parse("2026-12-18T02:00:00Z"));
        var probe = new AuditingProbeDO();
        probe.setId("probe-import");
        probe.setLabel("imported");
        var original = LocalDateTime.now(clock).minusDays(2);
        probe.setCreatedAt(original);
        assertThat(probe.isNew()).isFalse();
        aggregates.insert(probe);

        var stored = repository.findById(probe.getId()).orElseThrow();
        assertThat(stored.getCreatedAt()).isEqualTo(original);
        assertThat(stored.getUpdatedAt()).isEqualTo(LocalDateTime.now(clock));
    }

    @Test
    void handwrittenSqlKeepsExplicitAuditTimestamps() {
        var explicitCreated = LocalDateTime.of(2026, 12, 17, 5, 0);
        jdbc.update(
                "INSERT INTO auditing_probe (id, label, created_at, updated_at) VALUES (?, ?, ?, ?)",
                "probe-sql",
                "created",
                explicitCreated,
                explicitCreated);
        clock.set(Instant.parse("2026-12-17T06:00:00Z"));
        var explicitUpdated = LocalDateTime.of(2026, 12, 17, 7, 0);
        jdbc.update(
                "UPDATE auditing_probe SET label = ?, updated_at = ? WHERE id = ?",
                "updated",
                explicitUpdated,
                "probe-sql");

        var stored = repository.findById("probe-sql").orElseThrow();
        assertThat(stored.getCreatedAt()).isEqualTo(explicitCreated);
        assertThat(stored.getUpdatedAt()).isEqualTo(explicitUpdated);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {
        @Bean
        Clock leaseClock() {
            return Clock.fixed(Instant.EPOCH, ZoneId.of("UTC"));
        }

        @Bean
        @Primary
        MutableClock auditingTestClock() {
            return new MutableClock(Instant.parse("2026-12-17T00:00:00Z"), ZONE);
        }
    }

    static final class MutableClock extends Clock {
        private volatile Instant instant;
        private final ZoneId zone;

        MutableClock(Instant instant, ZoneId zone) {
            this.instant = Objects.requireNonNull(instant);
            this.zone = Objects.requireNonNull(zone);
        }

        void set(Instant instant) {
            this.instant = Objects.requireNonNull(instant);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class Application {}
}
