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
package io.github.loadup.components.runtime.deadline;

import java.time.Duration;
import java.util.OptionalLong;
import java.util.regex.Pattern;

/** Binds a monotonic synchronous call deadline that can cross trusted internal HTTP hops. */
public final class DeadlineContext {
    public static final String HEADER = "X-Loadup-Deadline-Ms";
    public static final long MAX_MILLIS = Duration.ofHours(24).toMillis();

    private static final long NANOS_PER_MILLI = 1_000_000L;
    private static final Pattern HEADER_VALUE = Pattern.compile("[1-9][0-9]{0,8}");
    private static final ScopedValue<Long> CURRENT = ScopedValue.newInstance();

    private DeadlineContext() {}

    public static OptionalLong currentDeadlineNanos() {
        return CURRENT.isBound() ? OptionalLong.of(CURRENT.get()) : OptionalLong.empty();
    }

    /** Runs within the earlier of {@code deadlineNanos} and any already bound deadline. */
    public static <T, X extends Throwable> T callWithin(long deadlineNanos, ScopedValue.CallableOp<T, X> action)
            throws X {
        long deadline = CURRENT.isBound() ? Math.min(CURRENT.get(), deadlineNanos) : deadlineNanos;
        return ScopedValue.where(CURRENT, deadline).call(action);
    }

    /** Creates a deadline from a positive budget while preserving an earlier bound deadline. */
    public static long limitFromBudget(Duration budget) {
        if (budget == null || budget.isZero() || budget.isNegative()) {
            throw new IllegalArgumentException("Deadline budget must be positive");
        }
        long nanos;
        try {
            nanos = budget.toNanos();
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException("Deadline budget is out of range");
        }
        long limit;
        try {
            limit = Math.addExact(System.nanoTime(), nanos);
        } catch (ArithmeticException overflow) {
            limit = Long.MAX_VALUE;
        }
        return CURRENT.isBound() ? Math.min(CURRENT.get(), limit) : limit;
    }

    /** Converts a propagated millisecond budget to an absolute deadline, saturated on overflow. */
    public static long deadlineFromHeader(int millis) {
        try {
            return Math.addExact(System.nanoTime(), millis * NANOS_PER_MILLI);
        } catch (ArithmeticException overflow) {
            return Long.MAX_VALUE;
        }
    }

    /** Returns a positive, ceiling-rounded remaining millisecond budget, or zero when expired. */
    public static long remainingMillis(long deadlineNanos) {
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0) {
            return 0;
        }
        long millis = (remaining + NANOS_PER_MILLI - 1) / NANOS_PER_MILLI;
        return Math.min(millis, MAX_MILLIS);
    }

    /** Parses a bounded positive header budget in milliseconds. */
    public static OptionalLong parseHeaderMillis(String value) {
        if (value == null || !HEADER_VALUE.matcher(value).matches()) {
            return OptionalLong.empty();
        }
        try {
            long millis = Long.parseLong(value);
            return millis <= MAX_MILLIS ? OptionalLong.of(millis) : OptionalLong.empty();
        } catch (NumberFormatException invalid) {
            return OptionalLong.empty();
        }
    }
}
