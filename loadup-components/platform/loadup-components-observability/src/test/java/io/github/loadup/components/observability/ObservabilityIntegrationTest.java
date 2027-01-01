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
package io.github.loadup.components.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import io.github.loadup.components.observability.autoconfigure.ObservabilityWebAutoConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.core.Ordered;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ObservabilityIntegrationTest {
    @Test
    void copiesCurrentTraceIdWithoutCreatingAnotherSpan() throws Exception {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("0123456789abcdef0123456789abcdef");

        MockHttpServletResponse response = new MockHttpServletResponse();
        new TraceResponseHeaderFilter(tracer).doFilter(new MockHttpServletRequest(), response, new MockFilterChain());

        assertThat(response.getHeader("traceId")).isEqualTo("0123456789abcdef0123456789abcdef");
        verify(tracer).currentSpan();
        verifyNoMoreInteractions(tracer);
    }

    @Test
    void omitsTraceHeaderWhenNoSpanIsActive() throws Exception {
        Tracer tracer = mock(Tracer.class);
        MockHttpServletResponse response = new MockHttpServletResponse();

        new TraceResponseHeaderFilter(tracer).doFilter(new MockHttpServletRequest(), response, new MockFilterChain());

        assertThat(response.getHeader("traceId")).isNull();
    }

    @Test
    void countsEnvelopeOutcomesWithoutHighCardinalityTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ApiResultMetrics metrics = new ApiResultMetrics(registry);
        metrics.record(true);
        metrics.record(false);
        metrics.record(false);

        assertThat(registry.get("loadup.api.responses")
                        .tag("outcome", "success")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(registry.get("loadup.api.responses")
                        .tag("outcome", "failure")
                        .counter()
                        .count())
                .isEqualTo(2.0);
    }

    @Test
    void servletAssemblyRegistersFilterAfterObservationAndBeforeSecurity() {
        var tracer = mock(Tracer.class);
        var span = mock(Span.class);
        var trace = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(trace);
        when(trace.traceId()).thenReturn("0123456789abcdef0123456789abcdef");
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ObservabilityWebAutoConfiguration.class))
                .withBean(Tracer.class, () -> tracer)
                .run(application -> {
                    assertThat(application).hasNotFailed().hasSingleBean(FilterRegistrationBean.class);
                    var registration = application.getBean(FilterRegistrationBean.class);
                    assertThat(registration.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 2);
                    assertThat(registration.getFilter()).isInstanceOf(TraceResponseHeaderFilter.class);
                    var request = new MockHttpServletRequest();
                    var response = new MockHttpServletResponse();
                    var invoked = new AtomicBoolean();
                    registration.getFilter().doFilter(request, response, (incoming, outgoing) -> {
                        assertThat(((MockHttpServletResponse) outgoing).getHeader("traceId"))
                                .isEqualTo("0123456789abcdef0123456789abcdef");
                        invoked.set(true);
                    });
                    assertThat(invoked).isTrue();
                    verify(tracer).currentSpan();
                    verifyNoMoreInteractions(tracer);
                });
    }

    @Test
    void nonWebApplicationDoesNotRegisterServletTraceFilter() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ObservabilityWebAutoConfiguration.class))
                .run(application ->
                        assertThat(application).hasNotFailed().doesNotHaveBean(FilterRegistrationBean.class));
    }

    @Test
    void servletTraceIntegrationRequiresApplicationTracer() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ObservabilityWebAutoConfiguration.class))
                .run(application -> assertThat(application).hasFailed());
    }
}
