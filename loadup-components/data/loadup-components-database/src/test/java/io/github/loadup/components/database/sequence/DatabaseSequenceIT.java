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
package io.github.loadup.components.database.sequence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.loadup.commons.error.CommonException;
import io.github.loadup.components.database.id.IdGenerator;
import io.github.loadup.components.testcontainers.annotation.ContainerType;
import io.github.loadup.components.testcontainers.annotation.EnableTestContainers;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(classes = DatabaseSequenceIT.Application.class)
@ActiveProfiles("test")
@EnableTestContainers(ContainerType.POSTGRESQL)
class DatabaseSequenceIT {
    private final SequenceRangeAllocator allocator;
    private final PlatformTransactionManager manager;

    @Autowired
    DatabaseSequenceIT(SequenceRangeAllocator allocator, PlatformTransactionManager manager, DataSource source) {
        this.allocator = allocator;
        this.manager = manager;
        ensureSchema(source, "loadup_sequence_allocation", "db/schema/sequence_allocation.sql");
    }

    private static void ensureSchema(DataSource source, String table, String resource) {
        JdbcTemplate jdbc = new JdbcTemplate(source);
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables"
                        + " WHERE table_schema = current_schema() AND table_name = ?",
                Integer.class,
                table);
        if (count == null || count == 0) {
            new ResourceDatabasePopulator(new ClassPathResource(resource)).execute(source);
        }
    }

    private SequenceScope scope(long maximum) {
        return new SequenceScope("it-" + UUID.randomUUID(), LocalDate.now(), maximum);
    }

    @Test
    void concurrentInitializationAndMultipleClients() throws Exception {
        SequenceScope scope = scope(10000);
        Set<Long> seen = ConcurrentHashMap.newKeySet();
        try (ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> tasks = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                tasks.add(workers.submit(() -> {
                    SequenceRange r = allocator.reserve(scope, 50);
                    for (long n = r.first(); n <= r.last(); n++) {
                        assertThat(seen.add(n)).isTrue();
                    }
                }));
            }
            for (Future<?> f : tasks) {
                f.get(20, TimeUnit.SECONDS);
            }
            assertThat(seen).hasSize(800);
        }
    }

    @Test
    void independentCommitSurvivesCallerRollback() {
        SequenceScope scope = scope(100);
        TransactionTemplate caller = new TransactionTemplate(manager);
        caller.executeWithoutResult(status -> {
            assertThat(allocator.reserve(scope, 10).first()).isEqualTo(1);
            status.setRollbackOnly();
        });
        assertThat(allocator.reserve(scope, 10).first()).isEqualTo(11);
    }

    @Test
    void finalRangeAndMaximumConflict() {
        SequenceScope scope = scope(13);
        assertThat(allocator.reserve(scope, 10)).isEqualTo(new SequenceRange(1, 10));
        assertThat(allocator.reserve(scope, 10)).isEqualTo(new SequenceRange(11, 13));
        assertThatThrownBy(() -> allocator.reserve(scope, 10))
                .isInstanceOfSatisfying(
                        CommonException.class,
                        e -> assertThat(e.getResultCode()).isEqualTo(DatabaseResultCodeEnum.EXHAUSTED));
        assertThatThrownBy(() -> allocator.reserve(new SequenceScope(scope.name(), scope.date(), 14), 10))
                .isInstanceOfSatisfying(
                        CommonException.class,
                        e -> assertThat(e.getResultCode()).isEqualTo(DatabaseResultCodeEnum.CONFIG_CONFLICT));
    }

    @Test
    void cachedClientsAndConcurrentBatchesUseDisjointDatabaseRanges() throws Exception {
        SequenceScope scope = scope(100000);
        Set<Long> seen = ConcurrentHashMap.newKeySet();
        SequenceProperties properties = new SequenceProperties();
        properties.setStep(500);
        try (SegmentSequence a = new SegmentSequence(allocator, properties, Clock.systemDefaultZone());
                SegmentSequence b = new SegmentSequence(allocator, properties, Clock.systemDefaultZone());
                ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> tasks = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                Sequence client = i % 2 == 0 ? a : b;
                tasks.add(workers.submit(() -> {
                    for (int round = 0; round < 20; round++) {
                        for (long id : client.nextBatch(scope, 37)) {
                            assertThat(seen.add(id)).isTrue();
                        }
                    }
                }));
            }
            for (Future<?> task : tasks) {
                task.get(20, TimeUnit.SECONDS);
            }
            assertThat(seen).hasSize(5920);
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class Application {}
}

@SpringBootTest(
        classes = DatabaseSequenceIT.Application.class,
        properties = {
            "loadup.database.schema=testdb",
            "loadup.flyway.locations=classpath:db/schema/mysql",
            "loadup.flyway.migrate-at-start=true"
        })
@ActiveProfiles("test")
@EnableTestContainers(value = ContainerType.MYSQL, reuse = false)
class DatabaseSequenceMySqlIT {
    @Test
    void flywayMigratesTheFixedDatabaseAndEnablesPublicIdApis(
            @Autowired Flyway flyway, @Autowired Sequence sequence, @Autowired IdGenerator ids) {
        assertThat(flyway.getConfiguration().getDefaultSchema()).isEqualTo("testdb");
        assertThat(flyway.info().applied())
                .extracting(migration -> migration.getScript())
                .containsExactly("V1__sequence_allocation.sql");
        assertThat(flyway.migrate().migrationsExecuted).isZero();

        assertThat(sequence.nextBatch(new SequenceScope("case", null, 100), 2)).containsExactly(1, 2);
        assertThat(sequence.next(new SequenceScope("CASE", null, 100))).isEqualTo(1);
        String first = ids.generate();
        assertThat(first).isNotBlank();
        assertThat(ids.generate()).isNotBlank().isNotEqualTo(first);
    }

    @Test
    void concurrentFirstUseReservesDistinctRanges(@Autowired SequenceRangeAllocator allocator) throws Exception {
        var scope = new SequenceScope("concurrent", null, 100);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var tasks = new ArrayList<Future<SequenceRange>>();
            for (int i = 0; i < 8; i++) {
                tasks.add(workers.submit(() -> {
                    start.await();
                    return allocator.reserve(scope, 5);
                }));
            }
            start.countDown();

            var ranges = new ArrayList<SequenceRange>();
            for (var task : tasks) {
                ranges.add(task.get(20, TimeUnit.SECONDS));
            }
            assertThat(ranges)
                    .containsExactlyInAnyOrderElementsOf(List.of(
                            new SequenceRange(1, 5),
                            new SequenceRange(6, 10),
                            new SequenceRange(11, 15),
                            new SequenceRange(16, 20),
                            new SequenceRange(21, 25),
                            new SequenceRange(26, 30),
                            new SequenceRange(31, 35),
                            new SequenceRange(36, 40)));
        }
    }

    @Test
    void reservationsSurviveCallerRollbackAndPreserveTheOriginalLimit(
            @Autowired SequenceRangeAllocator allocator, @Autowired PlatformTransactionManager manager) {
        var scope = new SequenceScope("bounded", null, 13);
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            assertThat(allocator.reserve(scope, 10)).isEqualTo(new SequenceRange(1, 10));
            status.setRollbackOnly();
        });
        assertThatThrownBy(() -> allocator.reserve(new SequenceScope("bounded", null, 14), 1))
                .isInstanceOfSatisfying(
                        CommonException.class,
                        failure ->
                                assertThat(failure.getResultCode()).isEqualTo(DatabaseResultCodeEnum.CONFIG_CONFLICT));
        assertThat(allocator.reserve(scope, 10)).isEqualTo(new SequenceRange(11, 13));
        assertThatThrownBy(() -> allocator.reserve(scope, 1))
                .isInstanceOfSatisfying(
                        CommonException.class,
                        failure -> assertThat(failure.getResultCode()).isEqualTo(DatabaseResultCodeEnum.EXHAUSTED));
    }
}
