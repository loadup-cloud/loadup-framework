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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class PipelineTest {
    @Test
    void explicitContextCoversStepsCleanupAndRecoveryAndRestoresTheCaller() {
        var key = new ContextKey<>("correlation", String.class);
        var outer = ExecutionContext.empty().with(key, "outer");
        var inner = ExecutionContext.empty().with(key, "inner");
        var events = new ArrayList<String>();
        var pipeline = Pipeline.<String, String>from((input, scope) -> {
                    events.add("step " + ContextHolder.get(key));
                    scope.defer(() -> events.add("cleanup " + ContextHolder.get(key)));
                    throw new IllegalArgumentException();
                })
                .recover(IllegalArgumentException.class, failure -> ContextHolder.get(key));

        ContextHolder.runWith(outer, () -> {
            assertThat(pipeline.run(inner, "request")).isEqualTo("inner");
            assertThat(ContextHolder.current()).isSameAs(outer);
        });
        assertThat(events).containsExactly("step inner", "cleanup inner");
        assertThat(ContextHolder.isBound()).isFalse();
    }

    @Test
    void composesTypedStepsAndKeepsEachExecutionScopeSeparate() throws Exception {
        var events = new ConcurrentLinkedQueue<String>();
        Step<String, Integer> parse = (input, scope) -> {
            scope.defer(() -> events.add(input));
            return Integer.parseInt(input);
        };
        var pipeline = Pipeline.from(parse.then(Step.of(number -> "value=" + number)));
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> pipeline.run("1"));
            var second = executor.submit(() -> pipeline.run("2"));
            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("value=1");
            assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo("value=2");
        }
        assertThat(events).containsExactlyInAnyOrder("1", "2");
    }

    @Test
    void earlyCompletionReturnsAResultAndOnlyCleansUpAcquiredResourcesInReverseOrder() {
        var events = new ArrayList<String>();
        Step<String, String> prepare = (input, scope) -> {
            scope.defer(() -> events.add("first resource"));
            scope.defer(() -> events.add("second resource"));
            return input;
        };
        var original = Pipeline.from(prepare.then(
                Step.choose("stop"::equals, Step.of(input -> "finished early"), (input, scope) -> {
                    scope.defer(() -> events.add("late resource"));
                    events.add("write");
                    return "finished normally";
                })));
        var pipeline = original.onFinally(input -> events.add("workflow cleanup"));

        assertThat(pipeline.run("stop")).isEqualTo("finished early");
        assertThat(events).containsExactly("second resource", "first resource", "workflow cleanup");
        events.clear();
        assertThat(original.run("go")).isEqualTo("finished normally");
        assertThat(events).containsExactly("write", "late resource", "second resource", "first resource");
    }

    @Test
    void cleanupPreservesTheOriginalFailureAndStillRunsTheRemainingActions() {
        var events = new ArrayList<String>();
        var original = new IllegalArgumentException("body");
        var cleanup = new IllegalStateException("cleanup");
        var pipeline = Pipeline.from((String input, PipelineScope scope) -> {
                    scope.defer(() -> events.add("remaining cleanup"));
                    scope.defer(() -> {
                        throw cleanup;
                    });
                    throw original;
                })
                .onFinally(input -> events.add("workflow cleanup"));

        assertThatThrownBy(() -> pipeline.run("request"))
                .isSameAs(original)
                .satisfies(error -> assertThat(error.getSuppressed()).containsExactly(cleanup));
        assertThat(events).containsExactly("remaining cleanup", "workflow cleanup");
    }

    @Test
    void cleanupFailureKeepsTheResultOnSuccess() {
        var events = new ArrayList<String>();
        var pipeline = Pipeline.from((String input, PipelineScope scope) -> {
                    scope.defer(() -> {
                        throw new IllegalStateException("cleanup");
                    });
                    return input;
                })
                .onFinally(events::add);

        assertThat(pipeline.run("ok")).isEqualTo("ok");
        assertThat(events).containsExactly("ok");
    }

    @Test
    void exceptionMappingUsesTheClosestTypeAndRunsAfterCleanup() {
        var events = new ArrayList<String>();
        var pipeline = Pipeline.<String, String>from((input, scope) -> {
                    throw switch (input) {
                        case "exact" -> new IllegalArgumentException();
                        case "nearest" -> new NumberFormatException();
                        default -> new IllegalStateException();
                    };
                })
                .onFinally(input -> events.add("cleanup"))
                .recover(RuntimeException.class, error -> "fallback")
                .recover(IllegalArgumentException.class, error -> {
                    events.add("mapped");
                    return "specific";
                });

        assertThat(pipeline.run("nearest")).isEqualTo("specific");
        assertThat(events).containsExactly("cleanup", "mapped");
        assertThat(pipeline.run("exact")).isEqualTo("specific");
        assertThat(pipeline.run("other")).isEqualTo("fallback");
    }

    @Test
    void errorsPropagateAfterCleanup() {
        var original = new AssertionError("body");
        var cleaned = new ArrayList<String>();
        var pipeline = Pipeline.<String, String>from((input, scope) -> {
                    throw original;
                })
                .recover(RuntimeException.class, error -> "unexpected")
                .onFinally(cleaned::add);

        assertThatThrownBy(() -> pipeline.run("request")).isSameAs(original);
        assertThat(cleaned).containsExactly("request");
    }
}
