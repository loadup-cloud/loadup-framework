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

import java.util.Objects;
import java.util.concurrent.Callable;

/**
 * Binds the read-only {@link ExecutionContext} for the current scope and exposes it to downstream code.
 *
 * <p>Bindings rely on JDK {@code ScopedValue} and are visible only to code running inside the binding scope. Ordinary
 * executors do not inherit them; use {@link #wrap(Runnable)} or {@link #wrapCallable(Callable)} to carry the current
 * bindings across a thread or task boundary.
 */
public final class ContextHolder {
    private static final ScopedValue<ExecutionContext> CURRENT = ScopedValue.newInstance();

    private ContextHolder() {}

    /**
     * Returns the context bound to the current scope, falling back to the shared empty context.
     *
     * @return the bound context, or the empty context when no binding is active
     */
    public static ExecutionContext current() {
        return CURRENT.orElse(ExecutionContext.empty());
    }

    /**
     * Reads a single value from the context bound to the current scope.
     *
     * @param key context key to resolve
     * @param <T> value type identified by {@code key}
     * @return the bound value, or {@code null} when the key is absent or no context is bound
     */
    public static <T> T get(ContextKey<T> key) {
        return current().get(key);
    }

    public static boolean isBound() {
        return CURRENT.isBound();
    }

    public static boolean isEmpty() {
        return current().isEmpty();
    }

    /**
     * Runs an action with the given context bound, restoring the caller's bindings afterwards.
     *
     * @param context context to bind for the duration of the action
     * @param action action to run inside the new scope
     */
    public static void runWith(ExecutionContext context, Runnable action) {
        Objects.requireNonNull(context, "execution context");
        Objects.requireNonNull(action, "action");
        ScopedValue.where(CURRENT, context).run(action);
    }

    /**
     * Calls an action with the given context bound and returns its result.
     *
     * @param context context to bind for the duration of the call
     * @param action action to call inside the new scope
     * @param <T> result type
     * @param <X> exception type the action may throw
     * @return the value produced by {@code action}
     * @throws X if {@code action} throws
     */
    public static <T, X extends Throwable> T callWith(ExecutionContext context, ScopedValue.CallableOp<T, X> action)
            throws X {
        Objects.requireNonNull(context, "execution context");
        Objects.requireNonNull(action, "action");
        return ScopedValue.where(CURRENT, context).call(action);
    }

    /**
     * Captures the immutable bindings now; ordinary executors do not inherit ScopedValue bindings.
     *
     * @param action action to run later with the captured bindings
     * @return a wrapper that rebinds the captured context before delegating
     */
    public static Runnable wrap(Runnable action) {
        Objects.requireNonNull(action, "action");
        ExecutionContext captured = current();
        return () -> runWith(captured, action);
    }

    /**
     * Captures the current bindings and returns a callable that rebinds them when invoked.
     *
     * @param action callable to execute later with the captured bindings
     * @param <T> result type of the callable
     * @return a callable that rebinds the captured context before delegating
     */
    public static <T> Callable<T> wrapCallable(Callable<T> action) {
        Objects.requireNonNull(action, "action");
        ExecutionContext captured = current();
        return () -> callWith(captured, action::call);
    }
}
