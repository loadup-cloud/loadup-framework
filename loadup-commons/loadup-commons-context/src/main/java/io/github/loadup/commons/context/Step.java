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
import java.util.function.Function;
import java.util.function.Predicate;

/** A typed transformation that can register cleanup for resources it acquires. */
@FunctionalInterface
public interface Step<I, O> {
    O apply(I input, PipelineScope scope);

    static <I, O> Step<I, O> of(Function<? super I, ? extends O> action) {
        Objects.requireNonNull(action, "action");
        return (input, scope) -> action.apply(input);
    }

    default <N> Step<I, N> then(Step<? super O, ? extends N> next) {
        Objects.requireNonNull(next, "next");
        return (input, scope) -> next.apply(apply(input, scope), scope);
    }

    /** Runs exactly one branch. Both branches produce the result of this step. */
    static <I, O> Step<I, O> choose(
            Predicate<? super I> condition,
            Step<? super I, ? extends O> whenTrue,
            Step<? super I, ? extends O> whenFalse) {
        Objects.requireNonNull(condition, "condition");
        Objects.requireNonNull(whenTrue, "whenTrue");
        Objects.requireNonNull(whenFalse, "whenFalse");
        return (input, scope) -> condition.test(input) ? whenTrue.apply(input, scope) : whenFalse.apply(input, scope);
    }
}
