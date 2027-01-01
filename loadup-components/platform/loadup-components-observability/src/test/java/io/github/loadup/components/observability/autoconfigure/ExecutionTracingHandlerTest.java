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

import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.observation.Observation;
import io.micrometer.tracing.Link;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

class ExecutionTracingHandlerTest {
    @Test
    void retriesStartNewRootsAndLinkTheOriginalPublisher() {
        var tracer = mock(Tracer.class);
        var spans = mock(Span.Builder.class, RETURNS_SELF);
        var contexts = mock(TraceContext.Builder.class, RETURNS_SELF);
        var source = mock(TraceContext.class);
        when(tracer.spanBuilder()).thenReturn(spans);
        when(spans.start()).thenReturn(mock(Span.class), mock(Span.class));
        when(tracer.traceContextBuilder()).thenReturn(contexts);
        when(contexts.build()).thenReturn(source);
        var handler = new ExecutionTracingHandler(tracer);
        for (int attempt = 0; attempt < 2; attempt++) {
            var context = new Observation.Context();
            context.setName("loadup.task.handle");
            context.put("loadup.task.traceparent", "00-6acbec3337e166039902f9081f537fff-1234567890abcdef-01");
            handler.onStart(context);
        }
        verify(spans, times(2)).setNoParent();
        verify(contexts, times(2)).traceId("6acbec3337e166039902f9081f537fff");
        verify(contexts, times(2)).spanId("1234567890abcdef");
        verify(spans, times(2)).addLink(new Link(source));
        verify(spans, times(2)).start();
    }

    @Test
    void linksSchedulerTriggersAndEndsRootSpans() {
        var tracer = mock(Tracer.class);
        var builder = mock(Span.Builder.class, RETURNS_SELF);
        var span = mock(Span.class, RETURNS_SELF);
        when(tracer.spanBuilder()).thenReturn(builder);
        when(builder.start()).thenReturn(span);
        var handler = new ExecutionTracingHandler(tracer);
        Assertions.assertSame(tracer, handler.getTracer());
        Assertions.assertFalse(handler.supportsContext(new Observation.Context()));
        var trigger = mock(Span.class);
        when(trigger.context()).thenReturn(mock(TraceContext.class));
        when(tracer.currentSpan()).thenReturn(null, trigger);
        for (String name : List.of("loadup.task.handle", "loadup.scheduler.execute", "loadup.scheduler.execute")) {
            var ctx = new Observation.Context();
            ctx.setName(name);
            Assertions.assertTrue(handler.supportsContext(ctx));
            handler.onStart(ctx);
            handler.onStop(ctx);
        }
        verify(builder).addLink(ArgumentMatchers.any(Link.class));
        verify(span, times(3)).end();
    }
}
