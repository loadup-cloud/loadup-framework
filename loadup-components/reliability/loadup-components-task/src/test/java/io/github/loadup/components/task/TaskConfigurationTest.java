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
package io.github.loadup.components.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.loadup.components.database.id.IdGenerator;
import io.github.loadup.components.scheduler.SchedulerProvider;
import io.github.loadup.components.scheduler.TaskSchedule;
import io.github.loadup.components.scheduler.autoconfigure.SchedulerAutoConfiguration;
import io.github.loadup.components.task.autoconfigure.TaskAutoConfiguration;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

class TaskConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskAutoConfiguration.class))
            .withBean(IdGenerator.class, () -> () -> "task-id")
            .withPropertyValues("loadup.task.worker-enabled=false");

    static Stream<Consumer<TaskProperties>> invalidSettings() {
        return Stream.of(
                p -> p.setTrigger(null),
                p -> p.setPollInterval(null),
                p -> p.setPollInterval(Duration.ZERO),
                p -> p.setLease(null),
                p -> p.setLease(Duration.ofMillis(-1)),
                p -> p.setLease(Duration.ofDays(30).plusMillis(1)),
                p -> p.setRetryDelay(null),
                p -> p.setRetryDelay(Duration.ofNanos(1)),
                p -> p.setRetryDelay(Duration.ofDays(1).plusMillis(1)),
                p -> p.setMaxAttempts(0),
                p -> p.setMaxAttempts(1001),
                p -> p.setMaxBatchesPerPoll(0),
                p -> p.setMaxBatchesPerPoll(11),
                p -> p.setIdlePollInterval(Duration.ZERO),
                p -> p.setWorkerThreads(0),
                p -> p.setWorkerThreads(65),
                p -> p.setBatchSize(0),
                p -> p.setBatchSize(1001));
    }

    @ParameterizedTest
    @MethodSource("invalidSettings")
    void invalidDeliverySettingsFailBeforeWorkerStarts(Consumer<TaskProperties> mutation) {
        TaskProperties settings = new TaskProperties();
        mutation.accept(settings);
        assertThatThrownBy(settings::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid task delivery settings");
    }

    static Stream<Consumer<TaskProperties.Policy>> invalidTypePolicies() {
        return Stream.of(
                p -> p.setMaxAttempts(0),
                p -> p.setMaxAttempts(1001),
                p -> p.setDedicatedThreads(-1),
                p -> p.setDedicatedThreads(65),
                p -> p.setLease(Duration.ofNanos(1)),
                p -> p.setLease(Duration.ofDays(30).plusMillis(1)));
    }

    @ParameterizedTest
    @MethodSource("invalidTypePolicies")
    void rejectsAnOutOfRangeEffectivePolicyForAConfiguredTask(Consumer<TaskProperties.Policy> mutation) {
        var properties = new TaskProperties();
        var policy = new TaskProperties.Policy();
        mutation.accept(policy);
        properties.setTypes(Map.of("order.expire", policy));
        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid task type policy");
    }

    @Test
    void rejectsPolicyWithoutLeaseWhenValidatedDirectly() {
        var policy = new TaskProperties.Policy();
        policy.setMaxAttempts(1);
        assertThatThrownBy(policy::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid task type policy");
    }

    @Test
    void typePoliciesInheritUnsetValuesAndApplyOnlyTheirOwnOverrides() {
        var settings = new TaskProperties();
        settings.setTaskType("order.expire");
        settings.setMaxAttempts(4);
        settings.setLease(Duration.ofSeconds(15));
        settings.setRetryDelay(Duration.ofSeconds(3));
        var partial = new TaskProperties.Policy();
        partial.setMaxAttempts(2);
        var fixed = new TaskProperties.Policy();
        fixed.setLease(Duration.ofSeconds(30));
        fixed.setRetryDelay(Duration.ofHours(8));
        fixed.setBackoff(TaskProperties.Backoff.FIXED);
        var capped = new TaskProperties.Policy();
        capped.setRetryDelay(Duration.ofHours(8));
        capped.setBackoff(TaskProperties.Backoff.EXPONENTIAL);
        settings.setTypes(Map.of("order.expire", partial, "fixed", fixed, "capped", capped));

        settings.validate();
        var expiration = settings.policy("order.expire");
        assertThat(expiration.getMaxAttempts()).isEqualTo(2);
        assertThat(expiration.getLease()).isEqualTo(Duration.ofSeconds(15));
        assertThat(expiration.getRetryDelay()).isEqualTo(Duration.ofSeconds(3));
        assertThat(expiration.retryBackoff().delayMillis(3)).isEqualTo(12000);
        assertThat(settings.policy("fixed").getLease()).isEqualTo(Duration.ofSeconds(30));
        assertThat(settings.policy("fixed").retryBackoff().delayMillis(3))
                .isEqualTo(Duration.ofHours(8).toMillis());
        assertThat(settings.policy("capped").retryBackoff().delayMillis(12))
                .isEqualTo(Duration.ofDays(1).toMillis());
        settings.setTypes(null);
        assertThat(settings.getTypes()).isEmpty();
        assertThat(settings.policy("order.expire").getMaxAttempts()).isEqualTo(4);
        var nullIntervals = new TaskProperties.Policy();
        nullIntervals.setRetryIntervals(null);
        assertThat(nullIntervals.getRetryIntervals()).isEmpty();
    }

    @Test
    void bindsBackoffAdaptersForDottedTaskTypes() {
        DataSource source = postgresDataSource();
        runner.withBean(DataSource.class, () -> source)
                .withBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(source))
                .withPropertyValues(
                        "loadup.task.retry-delay=1ms",
                        "loadup.task.worker-threads=3",
                        "loadup.task.types[order.expire].dedicated-threads=1",
                        "loadup.task.types[order.expire].backoff=fixed",
                        "loadup.task.types[order.notify].backoff=exponential",
                        "loadup.task.types[order.notify].retry-delay=3s",
                        "loadup.task.types[order.refresh].backoff=linear",
                        "loadup.task.types[order.refresh].retry-delay=2m",
                        "loadup.task.types[order.recover].backoff=fibonacci",
                        "loadup.task.types[order.sync].backoff=sequence",
                        "loadup.task.types[order.sync].retry-intervals[0]=5s",
                        "loadup.task.types[order.sync].retry-intervals[1]=45s")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var settings = context.getBean(TaskProperties.class);
                    assertThat(settings.getWorkerThreads()).isEqualTo(3);
                    assertThat(settings.policy("order.expire").getDedicatedThreads())
                            .isOne();
                    assertThat(settings.policy("order.notify").getDedicatedThreads())
                            .isZero();
                    assertThat(settings.policy("other").getDedicatedThreads()).isZero();
                    assertThat(settings.policy("order.expire").retryBackoff().delayMillis(3))
                            .isEqualTo(1);
                    var exponential = settings.policy("order.notify").retryBackoff();
                    assertThat(exponential.delayMillis(1)).isEqualTo(3000);
                    assertThat(exponential.delayMillis(2)).isEqualTo(6000);
                    var linear = settings.policy("order.refresh").retryBackoff();
                    assertThat(Stream.of(1, 2, 3).map(linear::delayMillis).toList())
                            .containsExactly(120000L, 240000L, 360000L);
                    assertThat(linear.delayMillis(1000))
                            .isEqualTo(Duration.ofDays(1).toMillis());
                    var fibonacci = settings.policy("order.recover").retryBackoff();
                    assertThat(Stream.of(1, 2, 3, 4, 5, 6)
                                    .map(fibonacci::delayMillis)
                                    .toList())
                            .containsExactly(1L, 1L, 2L, 3L, 5L, 8L);
                    assertThat(fibonacci.delayMillis(1000))
                            .isEqualTo(Duration.ofDays(1).toMillis());
                    var sequence = settings.policy("order.sync").retryBackoff();
                    assertThat(sequence.delayMillis(1)).isEqualTo(5000);
                    assertThat(sequence.delayMillis(2)).isEqualTo(45000);
                    assertThat(sequence.delayMillis(1000)).isEqualTo(45000);
                    var defaultBackoff = settings.policy("other").retryBackoff();
                    assertThat(defaultBackoff.delayMillis(22)).isEqualTo(1L << 20);
                });
    }

    static Stream<Consumer<TaskProperties.Policy>> invalidBackoffs() {
        return Stream.of(
                p -> p.setRetryDelay(Duration.ZERO),
                p -> p.setRetryDelay(Duration.ofDays(1).plusMillis(1)),
                p -> p.setRetryIntervals(List.of(Duration.ofSeconds(1))),
                p -> p.setBackoff(TaskProperties.Backoff.SEQUENCE),
                p -> {
                    p.setBackoff(TaskProperties.Backoff.SEQUENCE);
                    p.setRetryIntervals(List.of(Duration.ofSeconds(1), Duration.ofNanos(1)));
                },
                p -> {
                    p.setBackoff(TaskProperties.Backoff.SEQUENCE);
                    p.setRetryIntervals(List.of(Duration.ofDays(2)));
                },
                p -> {
                    p.setBackoff(TaskProperties.Backoff.SEQUENCE);
                    p.setRetryIntervals(List.of(Duration.ofSeconds(1)));
                    p.setRetryDelay(Duration.ofSeconds(1));
                });
    }

    @ParameterizedTest
    @MethodSource("invalidBackoffs")
    void rejectsInvalidBackoff(Consumer<TaskProperties.Policy> configure) {
        var settings = new TaskProperties();
        var policy = new TaskProperties.Policy();
        configure.accept(policy);
        settings.setTypes(Map.of("order.notify", policy));
        assertThatThrownBy(settings::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("backoff");
    }

    @Test
    void validatesTablePrefixAtStartup() {
        var properties = new TaskProperties();
        for (String prefix : new String[] {null, "Invalid_", "task name"}) {
            properties.setTablePrefix(prefix);
            assertThatThrownBy(properties::validate).hasMessage("Invalid task table prefix");
        }
        properties.setTablePrefix("");
        assertThatCode(properties::validate).doesNotThrowAnyException();
    }

    @Test
    void localWorkerDoesNotStartWithoutHandlers() {
        DataSource source = postgresDataSource();
        runner.withBean(DataSource.class, () -> source)
                .withBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(source))
                .withPropertyValues("loadup.task.worker-enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(TaskWorker.class);
                    assertThat(context.getBean(TaskWorker.class).isRunning()).isFalse();
                });
    }

    @Test
    void schedulerRegistersOnlyOneMinuteScannerAndKeepsLocalWorkerStopped() {
        SchedulerProvider provider = mock(SchedulerProvider.class);
        schedulerRunner()
                .withBean(SchedulerProvider.class, () -> provider)
                .withBean(TaskHandler.class, TaskConfigurationTest::handler)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    TaskWorker worker = context.getBean(TaskWorker.class);
                    worker.start();
                    assertThat(worker.isRunning()).isFalse();
                    var schedule = new TaskSchedule("loadup-task-scan", "0 * * * * ?");
                    verify(provider).start(eq(List.of(schedule)), any());
                });
    }

    @Test
    void schedulerWithoutHandlersDoesNotRegisterAScanner() {
        SchedulerProvider provider = mock(SchedulerProvider.class);
        schedulerRunner().withBean(SchedulerProvider.class, () -> provider).run(context -> {
            assertThat(context).hasNotFailed();
            verify(provider).start(eq(List.of()), any());
            assertThat(context.getBean(TaskWorker.class).isRunning()).isFalse();
        });
    }

    @Test
    void disabledWorkerDoesNotRequireASchedulerBinderWithRegisteredHandlers() {
        schedulerRunner()
                .withPropertyValues("loadup.task.worker-enabled=false")
                .withBean(TaskHandler.class, TaskConfigurationTest::handler)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(TaskWorker.class).isAutoStartup())
                            .isFalse();
                });
    }

    @Test
    void schedulerModeWithHandlersRequiresABinder() {
        schedulerRunner()
                .withBean(TaskHandler.class, TaskConfigurationTest::handler)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasRootCauseMessage("loadup.task.trigger=scheduler requires a Scheduler binder");
                });
    }

    private ApplicationContextRunner schedulerRunner() {
        DataSource source = postgresDataSource();
        return runner.withConfiguration(AutoConfigurations.of(SchedulerAutoConfiguration.class))
                .withBean(DataSource.class, () -> source)
                .withBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(source))
                .withPropertyValues("loadup.task.worker-enabled=true", "loadup.task.trigger=scheduler");
    }

    @Test
    void invalidHandlerTypesAreSkippedBeforeDispatchRejectsThem() {
        DataSource source = postgresDataSource();
        runner.withBean(DataSource.class, () -> source)
                .withBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(source))
                .withBean("nullHandler", TaskHandler.class, () -> handlerOf(null))
                .withBean("blankHandler", TaskHandler.class, () -> handlerOf(" "))
                .withBean(SimpleMeterRegistry.class, SimpleMeterRegistry::new)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseMessage("Invalid taskType");
                });
    }

    private static TaskHandler handler() {
        return handlerOf("order.expire");
    }

    private static TaskHandler handlerOf(String taskType) {
        return new TaskHandler() {
            @Override
            public String taskType() {
                return taskType;
            }

            @Override
            public void handle(TaskExecution task) {}
        };
    }

    @Test
    void minimumAndMaximumSupportedSettingsAreAccepted() {
        TaskProperties settings = new TaskProperties();
        settings.setPollInterval(Duration.ofMillis(1));
        settings.setIdlePollInterval(Duration.ofMillis(1));
        settings.setLease(Duration.ofMillis(1));
        settings.setRetryDelay(Duration.ofMillis(1));
        settings.setMaxAttempts(1);
        settings.setBatchSize(1);
        assertThatCode(settings::validate).doesNotThrowAnyException();
        assertThat(settings.getPollInterval()).isEqualTo(Duration.ofMillis(1));
        assertThat(settings.getIdlePollInterval()).isEqualTo(Duration.ofMillis(1));
        assertThat(settings.getLease()).isEqualTo(Duration.ofMillis(1));
        settings.setRetryDelay(Duration.ofDays(1));
        settings.setMaxAttempts(1000);
        settings.setBatchSize(1000);
        assertThatCode(settings::validate).doesNotThrowAnyException();
        assertThat(settings.getRetryDelay()).isEqualTo(Duration.ofDays(1));
        assertThat(settings.getMaxAttempts()).isEqualTo(1000);
        assertThat(settings.getBatchSize()).isEqualTo(1000);
    }

    @Test
    void disabledOrMissingDataSourceDoesNotExposeTaskBeans() {
        runner.run(context -> assertThat(context).doesNotHaveBean(JdbcTaskRepository.class));
        runner.withBean(DataSource.class, () -> mock(DataSource.class))
                .withPropertyValues("loadup.task.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(TaskDispatcher.class);
                });
    }

    @Test
    void assemblesWithoutObservabilityAndHonorsWorkerSwitch() {
        DataSource source = postgresDataSource();
        runner.withBean(DataSource.class, () -> source)
                .withBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(source))
                .run(context -> {
                    assertThat(context).hasSingleBean(JdbcTaskRepository.class);
                    assertThat(context).hasSingleBean(TaskDispatcher.class);
                    TaskWorker worker = context.getBean(TaskWorker.class);
                    assertThat(worker.isAutoStartup()).isFalse();
                    assertThat(worker.isRunning()).isFalse();
                });
    }

    @Test
    void rejectsTransactionManagerBoundToAnotherDataSource() {
        DataSource source = postgresDataSource();
        DataSource other = mock(DataSource.class);
        runner.withBean(DataSource.class, () -> source)
                .withBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(other))
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void gaugesUseSharedRegistryAndExistingRepository() {
        DataSource source = postgresDataSource();
        JdbcTaskRepository repository = mock(JdbcTaskRepository.class);
        doAnswer(call -> {
                    ((Runnable) call.getArgument(0)).run();
                    return null;
                })
                .when(repository)
                .withoutTransaction(any());
        when(repository.pendingCount()).thenReturn(3L);
        when(repository.failedCount()).thenReturn(2L);
        when(repository.oldestPendingSeconds()).thenReturn(12L);
        when(repository.pendingCount("order.expire")).thenReturn(4L);
        when(repository.failedCount("order.expire")).thenReturn(1L);
        when(repository.oldestPendingSeconds("order.expire")).thenReturn(30L);
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();
        ObservationRegistry observations = ObservationRegistry.create();
        runner.withBean(DataSource.class, () -> source)
                .withBean(TaskHandler.class, TaskConfigurationTest::handler)
                .withBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(source))
                .withBean(JdbcTaskRepository.class, () -> repository)
                .withBean(SimpleMeterRegistry.class, () -> metrics)
                .withBean(ObservationRegistry.class, () -> observations)
                .run(context -> {
                    assertThat(context.getBean(JdbcTaskRepository.class)).isSameAs(repository);
                    assertThat(context.getBean(ObservationRegistry.class)).isSameAs(observations);
                    assertThat(metrics.get("loadup.task.pending").gauge().value())
                            .isEqualTo(3);
                    assertThat(metrics.get("loadup.task.failed").gauge().value())
                            .isEqualTo(2);
                    assertThat(metrics.get("loadup.task.oldest.age").gauge().value())
                            .isEqualTo(12);
                    Tags alpha = Tags.of("task_type", "order.expire");
                    assertThat(metrics.get("loadup.task.type.pending")
                                    .tags(alpha)
                                    .gauge()
                                    .value())
                            .isEqualTo(4);
                    assertThat(metrics.get("loadup.task.type.failed")
                                    .tags(alpha)
                                    .gauge()
                                    .value())
                            .isEqualTo(1);
                    assertThat(metrics.get("loadup.task.type.oldest.age")
                                    .tags(alpha)
                                    .gauge()
                                    .value())
                            .isEqualTo(30);
                    when(repository.pendingCount()).thenReturn(0L);
                    assertThat(metrics.get("loadup.task.pending").gauge().value())
                            .isZero();
                });
        metrics.close();
    }

    private static DataSource postgresDataSource() {
        var source = mock(DataSource.class);
        var connection = mock(Connection.class);
        var metadata = mock(DatabaseMetaData.class);
        try {
            when(source.getConnection()).thenReturn(connection);
            when(connection.getMetaData()).thenReturn(metadata);
            when(metadata.getDatabaseProductName()).thenReturn("PostgreSQL");
        } catch (SQLException failure) {
            throw new AssertionError(failure);
        }
        return source;
    }
}
