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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * An immutable synchronous workflow. Each invocation owns its cleanup scope.
 * Steps and callbacks shared across invocations must be thread-safe.
 */
public final class Pipeline<I, O> {
    private static final System.Logger LOGGER = System.getLogger(Pipeline.class.getName());
    private final Step<I, O> steps;
    private final List<Consumer<? super I>> finalizers;
    private final Map<Class<? extends RuntimeException>, Function<RuntimeException, O>> recoveries;

    private Pipeline(
            Step<I, O> steps,
            List<Consumer<? super I>> finalizers,
            Map<Class<? extends RuntimeException>, Function<RuntimeException, O>> recoveries) {
        this.steps = steps;
        this.finalizers = finalizers;
        this.recoveries = recoveries;
    }

    public static <I, O> Pipeline<I, O> from(Step<I, O> steps) {
        return new Pipeline<>(Objects.requireNonNull(steps, "steps"), List.of(), Map.of());
    }

    /** Registers an action for every invocation, including branches that complete early. */
    public Pipeline<I, O> onFinally(Consumer<? super I> finalizer) {
        var copy = new ArrayList<>(finalizers);
        copy.add(Objects.requireNonNull(finalizer, "finalizer"));
        return new Pipeline<>(steps, List.copyOf(copy), recoveries);
    }

    /** Maps this type and its subclasses after cleanup. The closest registered class wins. */
    public <E extends RuntimeException> Pipeline<I, O> recover(Class<E> type, Function<? super E, ? extends O> mapper) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(mapper, "mapper");
        var copy = new HashMap<>(recoveries);
        if (copy.putIfAbsent(type, failure -> mapper.apply(type.cast(failure))) != null) {
            throw new IllegalArgumentException("Pipeline already maps " + type.getName());
        }
        return new Pipeline<>(steps, finalizers, Map.copyOf(copy));
    }

    public O run(I input) {
        var cleanups = new CleanupStack();
        for (var finalizer : finalizers) {
            cleanups.defer(() -> finalizer.accept(input));
        }
        try {
            return cleanups.call(
                    () -> steps.apply(input, cleanups::defer),
                    failure -> LOGGER.log(System.Logger.Level.WARNING, "Pipeline cleanup failed", failure));
        } catch (RuntimeException failure) {
            return mapFailure(failure);
        }
    }

    /** Binds context for the steps, cleanup and recovery, then restores the caller's context. */
    public O run(ExecutionContext context, I input) {
        return ContextHolder.callWith(context, () -> run(input));
    }

    private O mapFailure(RuntimeException failure) {
        for (Class<?> type = failure.getClass(); type != null; type = type.getSuperclass()) {
            var mapper = recoveries.get(type);
            if (mapper != null) {
                return mapper.apply(failure);
            }
        }
        throw failure;
    }
}
