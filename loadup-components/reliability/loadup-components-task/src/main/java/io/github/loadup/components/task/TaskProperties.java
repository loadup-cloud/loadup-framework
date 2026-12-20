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

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("loadup.task")
/** Configuration properties for task dispatch and retry. */
public class TaskProperties {
    /** Task trigger type. */
    public enum Trigger {
        LOCAL,
        SCHEDULER
    }

    /** Retry backoff strategy. */
    public enum Backoff {
        FIXED,
        EXPONENTIAL,
        LINEAR,
        FIBONACCI,
        SEQUENCE
    }

    private String tablePrefix = "loadup_";
    private String taskType;

    public String getTablePrefix() {
        return tablePrefix;
    }

    public void setTablePrefix(String tablePrefix) {
        this.tablePrefix = tablePrefix;
    }

    public String getTaskType() {
        return taskType;
    }

    public void setTaskType(String value) {
        taskType = value;
    }

    private boolean workerEnabled = true;
    private Trigger trigger = Trigger.LOCAL;
    private Duration pollInterval = Duration.ofMinutes(1);
    private Duration lease = Duration.ofMinutes(2);
    private Duration retryDelay = Duration.ofSeconds(5);
    private int maxAttempts = 8;
    private int batchSize = 10;
    private int workerThreads = 4;
    private int maxBatchesPerPoll = 1;
    private Duration idlePollInterval;

    public int getMaxBatchesPerPoll() {
        return maxBatchesPerPoll;
    }

    public void setMaxBatchesPerPoll(int value) {
        maxBatchesPerPoll = value;
    }

    public Duration getIdlePollInterval() {
        return idlePollInterval;
    }

    public void setIdlePollInterval(Duration value) {
        idlePollInterval = value;
    }

    public int getWorkerThreads() {
        return workerThreads;
    }

    public void setWorkerThreads(int value) {
        workerThreads = value;
    }

    private Map<String, Policy> types = new HashMap<>();

    public Map<String, Policy> getTypes() {
        return types;
    }

    public void setTypes(Map<String, Policy> value) {
        types = value == null ? Map.of() : Map.copyOf(value);
    }

    public Policy policy(String type) {
        var overrides = types.get(type);
        if (overrides == null) {
            return new Policy(maxAttempts, lease, retryDelay, Backoff.EXPONENTIAL, List.of(), 0);
        }
        var backoff = overrides.backoff == null ? Backoff.EXPONENTIAL : overrides.backoff;
        var delay = overrides.retryDelay;
        if (delay == null && backoff != Backoff.SEQUENCE) {
            delay = retryDelay;
        }
        return new Policy(
                overrides.maxAttempts == null ? maxAttempts : overrides.maxAttempts,
                overrides.lease == null ? lease : overrides.lease,
                delay,
                backoff,
                overrides.retryIntervals,
                overrides.dedicatedThreads);
    }

    public static class Policy {
        private int dedicatedThreads;
        private Integer maxAttempts;
        private Duration lease;
        private Duration retryDelay;
        private Backoff backoff;
        private List<Duration> retryIntervals = List.of();

        public Policy() {}

        private Policy(
                int attempts,
                Duration lease,
                Duration delay,
                Backoff backoff,
                List<Duration> retryIntervals,
                int dedicatedThreads) {
            this.dedicatedThreads = dedicatedThreads;
            this.maxAttempts = attempts;
            this.lease = lease;
            this.retryDelay = delay;
            this.backoff = backoff;
            this.retryIntervals = retryIntervals;
        }

        /** Zero shares the dispatcher pool. A positive value reserves a pool for this type. */
        public int getDedicatedThreads() {
            return dedicatedThreads;
        }

        public void setDedicatedThreads(int value) {
            dedicatedThreads = value;
        }

        public Integer getMaxAttempts() {
            return maxAttempts;
        }

        public void setMaxAttempts(Integer value) {
            maxAttempts = value;
        }

        public Duration getLease() {
            return lease;
        }

        public void setLease(Duration value) {
            lease = value;
        }

        public Duration getRetryDelay() {
            return retryDelay;
        }

        public void setRetryDelay(Duration value) {
            retryDelay = value;
        }

        public Backoff getBackoff() {
            return backoff;
        }

        public void setBackoff(Backoff value) {
            backoff = value;
        }

        public List<Duration> getRetryIntervals() {
            return retryIntervals;
        }

        public void setRetryIntervals(List<Duration> value) {
            retryIntervals = value == null ? List.of() : List.copyOf(value);
        }

        TaskRetryBackoff retryBackoff() {
            return switch (backoff) {
                case FIXED -> new TaskRetryBackoff.Fixed(retryDelay.toMillis());
                case EXPONENTIAL -> new TaskRetryBackoff.Exponential(retryDelay.toMillis());
                case LINEAR -> new TaskRetryBackoff.Linear(retryDelay.toMillis());
                case FIBONACCI -> new TaskRetryBackoff.Fibonacci(retryDelay.toMillis());
                case SEQUENCE -> new TaskRetryBackoff.Sequence(retryIntervals);
            };
        }

        void validate() {
            if (dedicatedThreads < 0
                    || dedicatedThreads > 64
                    || maxAttempts < 1
                    || maxAttempts > 1000
                    || lease == null
                    || lease.toMillis() < 1
                    || lease.compareTo(Duration.ofDays(30)) > 0) {
                throw new IllegalArgumentException("Invalid task type policy");
            }
            if (backoff == Backoff.SEQUENCE) {
                if (retryDelay != null
                        || retryIntervals.isEmpty()
                        || !retryIntervals.stream().allMatch(TaskProperties::validRetryDelay)) {
                    throw new IllegalArgumentException(
                            "Sequence backoff requires retry-intervals between 1ms and 24h and no retry-delay");
                }
            } else if (!retryIntervals.isEmpty() || !validRetryDelay(retryDelay)) {
                throw new IllegalArgumentException(
                        backoff + " backoff requires retry-delay between 1ms and 24h and no retry-intervals");
            }
        }
    }

    interface TaskRetryBackoff {
        long MAX_DELAY_MILLIS = Duration.ofDays(1).toMillis();

        /** Returns the delay after the failed attempt. The first attempt is numbered one. */
        long delayMillis(int attempt);

        record Fixed(long intervalMillis) implements TaskRetryBackoff {
            @Override
            public long delayMillis(int attempt) {
                return intervalMillis;
            }
        }

        record Exponential(long initialIntervalMillis) implements TaskRetryBackoff {
            @Override
            public long delayMillis(int attempt) {
                long multiplier = 1L << Math.min(20, attempt - 1);
                return Math.min(MAX_DELAY_MILLIS, initialIntervalMillis * multiplier);
            }
        }

        record Linear(long initialIntervalMillis) implements TaskRetryBackoff {
            @Override
            public long delayMillis(int attempt) {
                return Math.min(MAX_DELAY_MILLIS, initialIntervalMillis * attempt);
            }
        }

        record Fibonacci(long initialIntervalMillis) implements TaskRetryBackoff {
            @Override
            public long delayMillis(int attempt) {
                long previous = 0;
                long delay = initialIntervalMillis;
                for (int index = 1; index < attempt && delay < MAX_DELAY_MILLIS; index++) {
                    long next = previous + delay;
                    previous = delay;
                    delay = next;
                }
                return Math.min(MAX_DELAY_MILLIS, delay);
            }
        }

        record Sequence(List<Duration> intervals) implements TaskRetryBackoff {
            @Override
            public long delayMillis(int attempt) {
                return intervals.get(Math.min(attempt, intervals.size()) - 1).toMillis();
            }
        }
    }

    private static boolean validRetryDelay(Duration delay) {
        return delay != null && delay.compareTo(Duration.ofMillis(1)) >= 0 && delay.compareTo(Duration.ofDays(1)) <= 0;
    }

    public void validate() {
        if (tablePrefix == null || !tablePrefix.matches("(?:[a-z][a-z0-9_]{0,48})?")) {
            throw new IllegalArgumentException("Invalid task table prefix");
        }
        if (taskType != null) {
            TaskSubmission.required(taskType, "taskType", 128);
        }
        if (workerThreads < 1
                || workerThreads > 64
                || trigger == null
                || pollInterval == null
                || pollInterval.toMillis() < 1
                || (idlePollInterval != null && idlePollInterval.toMillis() < 1)
                || maxBatchesPerPoll < 1
                || maxBatchesPerPoll > 10
                || lease == null
                || lease.toMillis() < 1
                || lease.compareTo(Duration.ofDays(30)) > 0
                || !validRetryDelay(retryDelay)
                || maxAttempts < 1
                || maxAttempts > 1000
                || batchSize < 1
                || batchSize > 1000) {
            throw new IllegalArgumentException("Invalid task delivery settings");
        }
        types.keySet().forEach(type -> {
            TaskSubmission.required(type, "taskType", 128);
            policy(type).validate();
        });
    }

    public boolean isWorkerEnabled() {
        return workerEnabled;
    }

    public void setWorkerEnabled(boolean value) {
        workerEnabled = value;
    }

    public Trigger getTrigger() {
        return trigger;
    }

    public void setTrigger(Trigger value) {
        trigger = value;
    }

    public Duration getPollInterval() {
        return pollInterval;
    }

    public void setPollInterval(Duration value) {
        pollInterval = value;
    }

    public Duration getLease() {
        return lease;
    }

    public void setLease(Duration value) {
        lease = value;
    }

    public Duration getRetryDelay() {
        return retryDelay;
    }

    public void setRetryDelay(Duration value) {
        retryDelay = value;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int value) {
        maxAttempts = value;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int value) {
        batchSize = value;
    }
}
