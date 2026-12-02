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
package io.github.loadup.commons.context;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;

/** Per-invocation cleanup shared by the service template and pipeline. */
final class CleanupStack {
    private final Deque<Runnable> actions = new ArrayDeque<>();

    void defer(Runnable cleanup) {
        actions.push(cleanup);
    }

    <T, X extends Throwable> T call(ScopedValue.CallableOp<T, X> action) throws X {
        return call(action, null);
    }

    <T, X extends Throwable> T call(
            ScopedValue.CallableOp<T, X> action, Consumer<RuntimeException> reportCleanupFailure) throws X {
        T result;
        try {
            result = action.call();
        } catch (Throwable failure) {
            finish(failure, reportCleanupFailure);
            throw failure;
        }
        finish(null, reportCleanupFailure);
        return result;
    }

    private void finish(Throwable primary, Consumer<RuntimeException> reportCleanupFailure) {
        Throwable first = primary;
        while (!actions.isEmpty()) {
            try {
                actions.pop().run();
            } catch (RuntimeException | Error failure) {
                if (first != null) {
                    if (failure != first) {
                        first.addSuppressed(failure);
                    }
                } else if (reportCleanupFailure != null && failure instanceof RuntimeException exception) {
                    reportCleanupFailure.accept(exception);
                } else {
                    first = failure;
                }
            }
        }
        if (primary == null) {
            if (first instanceof RuntimeException exception) {
                throw exception;
            }
            if (first instanceof Error error) {
                throw error;
            }
        }
    }
}
