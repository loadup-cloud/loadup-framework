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
package io.github.loadup.components.http;

import io.micrometer.context.ContextSnapshotFactory;
import io.micrometer.observation.contextpropagation.ObservationThreadLocalAccessor;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.Lock;
import java.util.function.Supplier;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.core5.http.ClassicHttpRequest;

/** A caller's budget covers signing, pool acquisition, and reading the complete response. */
final class HttpExchangeDeadline {
    // Carry the real parent observation into RestClient; never copy security credentials or a live digest.
    private static final ContextSnapshotFactory TRACING = ContextSnapshotFactory.builder()
            .captureKeyPredicate(
                    key -> ObservationThreadLocalAccessor.KEY.equals(key) || "micrometer.tracing".equals(key))
            .build();
    private static final ScopedValue<HttpExchangeDeadline> ACTIVE = ScopedValue.newInstance();

    private final long deadlineNanos;
    private volatile HttpUriRequestBase request;
    private volatile boolean cancelled;

    HttpExchangeDeadline(long deadlineNanos) {
        this.deadlineNanos = deadlineNanos;
    }

    long deadlineNanos() {
        return deadlineNanos;
    }

    static OptionalLong activeDeadlineNanos() {
        return ACTIVE.isBound() ? OptionalLong.of(ACTIVE.get().deadlineNanos) : OptionalLong.empty();
    }

    void lock(Lock lock) {
        try {
            if (!lock.tryLock(remaining(), TimeUnit.NANOSECONDS)) {
                throw timeout();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw timeout();
        }
    }

    <T> T run(Semaphore slots, Duration acquireTimeout, HttpPoolMetrics.State metrics, Supplier<T> exchange) {
        var parent = TRACING.captureAll();
        long start = metrics.start();
        long waitNanos;
        try {
            waitNanos = Math.min(remaining(), acquireTimeout.toNanos());
        } catch (ArithmeticException overflow) {
            waitNanos = remaining();
        }
        try {
            if (!slots.tryAcquire(waitNanos, TimeUnit.NANOSECONDS)) {
                metrics.record(start, "timeout");
                throw timeout();
            }
        } catch (InterruptedException interrupted) {
            metrics.record(start, "interrupted");
            Thread.currentThread().interrupt();
            throw timeout();
        }
        var work = new FutureTask<T>(() -> ScopedValue.where(ACTIVE, this).call(() -> {
            try (var ignored = parent.setThreadLocals()) {
                check();
                return exchange.get();
            }
        }));
        try {
            Thread.ofVirtual()
                    .name("loadup-http-deadline")
                    .inheritInheritableThreadLocals(false)
                    .start(() -> {
                        try {
                            work.run();
                        } finally {
                            // Keep the slot until the work actually exits, even if a signer ignores interrupts.
                            slots.release();
                        }
                    });
        } catch (RuntimeException | Error failure) {
            slots.release();
            throw failure;
        }

        try {
            var response = work.get(remaining(), TimeUnit.NANOSECONDS);
            check();
            return response;
        } catch (TimeoutException | HttpCallException expired) {
            cancel(work);
            throw timeout();
        } catch (InterruptedException interrupted) {
            cancel(work);
            Thread.currentThread().interrupt();
            throw timeout();
        } catch (ExecutionException failure) {
            switch (failure.getCause()) {
                case RuntimeException runtime -> throw runtime;
                case Error error -> throw error;
                default -> throw new IllegalStateException("HTTP exchange failed");
            }
        }
    }

    static void attach(ClassicHttpRequest request) {
        if (ACTIVE.isBound()) {
            var deadline = ACTIVE.get();
            if (!(request instanceof HttpUriRequestBase cancellable)) {
                throw new IllegalStateException("Timed HTTP request must support cancellation");
            }
            deadline.request = cancellable;
            deadline.check();
        }
    }

    void check() {
        remaining();
    }

    private long remaining() {
        long remaining = deadlineNanos - System.nanoTime();
        if (cancelled || remaining <= 0) {
            throw timeout();
        }
        return remaining;
    }

    private void cancel(FutureTask<?> work) {
        cancelled = true;
        work.cancel(true);
        var active = request;
        if (active != null) {
            active.cancel();
        }
    }

    private static HttpCallException timeout() {
        return new HttpCallException(HttpCallException.Kind.TIMEOUT);
    }
}
