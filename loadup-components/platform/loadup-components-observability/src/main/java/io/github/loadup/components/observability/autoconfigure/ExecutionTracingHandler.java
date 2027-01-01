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
package io.github.loadup.components.observability.autoconfigure;

import io.micrometer.observation.Observation;
import io.micrometer.tracing.Link;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.TracingObservationHandler;

/** Durable execution boundaries start new roots, even inside a polling span. */
final class ExecutionTracingHandler implements TracingObservationHandler<Observation.Context> {
    private final Tracer tracer;

    ExecutionTracingHandler(Tracer tracer) {
        this.tracer = tracer;
    }

    @Override
    public Tracer getTracer() {
        return tracer;
    }

    @Override
    public boolean supportsContext(Observation.Context context) {
        return "loadup.task.handle".equals(context.getName()) || "loadup.scheduler.execute".equals(context.getName());
    }

    @Override
    public void onStart(Observation.Context context) {
        var builder = tracer.spanBuilder().setNoParent().name(context.getName());
        if ("loadup.task.handle".equals(context.getName())) {
            builder.kind(Span.Kind.CONSUMER);
            // TaskTrace validates the W3C v00 carrier before attaching it to this context.
            String parent = context.get("loadup.task.traceparent");
            if (parent != null) {
                var source = tracer.traceContextBuilder()
                        .traceId(parent.substring(3, 35))
                        .spanId(parent.substring(36, 52))
                        .sampled((Character.digit(parent.charAt(54), 16) & 1) != 0)
                        .build();
                builder.addLink(new Link(source));
            }
        } else {
            var trigger = tracer.currentSpan();
            if (trigger != null) builder.addLink(new Link(trigger));
        }
        getTracingContext(context).setSpan(builder.start());
    }

    @Override
    public void onStop(Observation.Context context) {
        var span = getRequiredSpan(context);
        tagSpan(context, span);
        endSpan(context, span);
    }
}
