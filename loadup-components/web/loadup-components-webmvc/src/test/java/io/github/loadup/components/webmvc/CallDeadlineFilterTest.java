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
package io.github.loadup.components.webmvc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.loadup.components.runtime.deadline.DeadlineContext;
import jakarta.servlet.FilterChain;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

class CallDeadlineFilterTest {
    private final CallDeadlineFilter filter =
            new CallDeadlineFilter(JsonMapper.builder().build());

    @Test
    void bindsAndClearsPropagatedRemainingBudgetAroundTheRequest() throws Exception {
        var request = new MockHttpServletRequest();
        request.addHeader(DeadlineContext.HEADER, "500");
        var response = new MockHttpServletResponse();
        var observed = new AtomicLong();
        FilterChain chain = (served, answer) -> {
            assertThat(DeadlineContext.currentDeadlineNanos()).isPresent();
            observed.set(DeadlineContext.currentDeadlineNanos().getAsLong());
        };
        long started = System.nanoTime();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(observed.get()).isGreaterThan(System.nanoTime());
        assertThat(Duration.ofNanos(observed.get() - started))
                .isGreaterThanOrEqualTo(Duration.ofMillis(500))
                .isLessThan(Duration.ofSeconds(1));
        assertThat(DeadlineContext.currentDeadlineNanos()).isEmpty();
    }

    @Test
    void leavesRequestsWithoutTheHeaderUnbound() throws Exception {
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        var observed = new AtomicBoolean(true);
        FilterChain chain = (served, answer) ->
                observed.set(DeadlineContext.currentDeadlineNanos().isPresent());

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(observed).isFalse();
    }

    @Test
    void rejectsMalformedRepeatedAndOversizedHeadersBeforeTheChain() throws Exception {
        for (String value : new String[] {"0", "-1", "01", "abc", "86400001"}) {
            var request = new MockHttpServletRequest();
            request.addHeader(DeadlineContext.HEADER, value);
            var response = new MockHttpServletResponse();
            var called = new AtomicBoolean();
            FilterChain chain = (served, answer) -> called.set(true);

            filter.doFilter(request, response, chain);

            assertThat(response.getStatus()).isEqualTo(400);
            assertThat(response.getContentAsString())
                    .contains("HTTP_DEADLINE_INVALID")
                    .doesNotContain(value);
            assertThat(called).isFalse();
        }
        var repeated = new MockHttpServletRequest();
        repeated.addHeader(DeadlineContext.HEADER, "100");
        repeated.addHeader(DeadlineContext.HEADER, "200");
        var repeatedResponse = new MockHttpServletResponse();
        filter.doFilter(repeated, repeatedResponse, (served, answer) -> {
            throw new AssertionError("repeated header must not reach the chain");
        });
        assertThat(repeatedResponse.getStatus()).isEqualTo(400);
        assertThat(repeatedResponse.getContentAsString()).contains("HTTP_DEADLINE_INVALID");
    }

    @Test
    void rejectsAnExpiredDispatchUsingTheSavedDeadline() throws Exception {
        var request = new MockHttpServletRequest();
        request.setAttribute(CallDeadlineFilter.DEADLINE_ATTRIBUTE, System.nanoTime() - 1_000_000L);
        var response = new MockHttpServletResponse();
        var called = new AtomicBoolean();
        FilterChain chain = (served, answer) -> called.set(true);

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).contains("HTTP_DEADLINE_EXCEEDED");
        assertThat(called).isFalse();
    }
}
