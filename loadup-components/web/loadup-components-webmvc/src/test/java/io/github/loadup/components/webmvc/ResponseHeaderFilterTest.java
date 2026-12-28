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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.security.web.header.writers.CacheControlHeadersWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;

class ResponseHeaderFilterTest {

    private static final ResponseHeaderProperties PROPERTIES = new ResponseHeaderProperties(List.of(
            new ResponseHeaderProperties.Rule(
                    List.of("/api/cashier/**"), Map.of("Cache-Control", "no-store", "Referrer-Policy", "no-referrer")),
            new ResponseHeaderProperties.Rule(
                    List.of("/api/acquire/**", "/api/files/uploads", "/api/files/uploads/*/grant"),
                    Map.of("Cache-Control", "no-store")),
            new ResponseHeaderProperties.Rule(List.of("/api/admin/**"), Map.of("Cache-Control", "no-store"))));

    private final ResponseHeaderFilter filter = new ResponseHeaderFilter(PROPERTIES);

    private MockHttpServletRequest request(String path) {
        var request = new MockHttpServletRequest("POST", path);
        request.setRequestURI(path);
        return request;
    }

    @Test
    void appliesConfiguredHeadersBeforeBusinessHandling() throws Exception {
        var request = request("/api/cashier/payments/start");
        var response = new MockHttpServletResponse();
        var chain = new AtomicInteger();

        filter.doFilter(request, response, (rq, rs) -> {
            var mock = (MockHttpServletResponse) rs;
            assertThat(mock.getHeader("Cache-Control")).isEqualTo("no-store");
            assertThat(mock.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
            chain.incrementAndGet();
            mock.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            mock.getWriter().write("{\"result\":{\"status\":\"FAILURE\"}}");
        });

        assertThat(chain).hasValue(1);
        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_UNAUTHORIZED);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
    }

    @Test
    void matchesAntPatternsAndLeavesOtherPathsUntouched() throws Exception {
        assertHeaders(request("/api/files/uploads"), Map.of("Cache-Control", "no-store"));
        assertHeaders(request("/api/files/uploads/token-1/grant"), Map.of("Cache-Control", "no-store"));
        assertHeaders(request("/api/files/uploads/token-1"), Map.of());
        assertHeaders(request("/assets/app.js"), Map.of());
    }

    @Test
    void stripsContextPathAndMatchesTheApplicationPath() throws Exception {
        var request = request("/app/api/cashier/order/summary");
        request.setContextPath("/app");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (rq, rs) -> {});

        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
    }

    @Test
    void doesNotStripAContextPathThatOnlySharesAPrefixWithTheUri() throws Exception {
        var request = request("/application/api/cashier/order/summary");
        request.setContextPath("/app");
        assertHeaders(request, Map.of());
    }

    @Test
    void reappliesHeadersOnErrorDispatchUsingTheOriginalRequestUri() throws Exception {
        var request = request("/app/error");
        request.setContextPath("/app");
        request.setDispatcherType(DispatcherType.ERROR);
        request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/app/api/cashier/order/summary");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (rq, rs) -> {});

        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
    }

    @Test
    void appliesRulesInOrderAndLetsLaterRulesOverrideTheSameHeader() throws Exception {
        var properties = new ResponseHeaderProperties(List.of(
                new ResponseHeaderProperties.Rule(
                        List.of("/api/shared/**"), Map.of("Cache-Control", "no-cache", "X-Scope", "first")),
                new ResponseHeaderProperties.Rule(
                        List.of("/api/shared/secret"), Map.of("Cache-Control", "no-store", "X-Scope", "second"))));
        var request = request("/api/shared/secret");
        var response = new MockHttpServletResponse();

        new ResponseHeaderFilter(properties).doFilter(request, response, (rq, rs) -> {});

        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("X-Scope")).isEqualTo("second");
    }

    @Test
    void doesNotSetHeadersWhenNoRulesAreConfigured() throws Exception {
        var response = new MockHttpServletResponse();
        var chain = new AtomicInteger();

        new ResponseHeaderFilter(new ResponseHeaderProperties(List.of()))
                .doFilter(request("/api/cashier/payments/start"), response, (rq, rs) -> chain.incrementAndGet());

        assertThat(chain).hasValue(1);
        assertThat(response.getHeaderNames()).isEmpty();
    }

    @Test
    void configuredHeadersAreNotReplacedBySpringSecurityHeaderWriters() throws Exception {
        var securityWriters = new HeaderWriterFilter(List.of(
                new CacheControlHeadersWriter(),
                new ReferrerPolicyHeaderWriter(ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN)));
        var request = request("/api/cashier/payments/start");
        var response = new MockHttpServletResponse();

        filter.doFilter(
                request,
                response,
                (rq, rs) -> securityWriters.doFilter(rq, rs, (innerRequest, innerResponse) -> {
                    var httpResponse = (HttpServletResponse) innerResponse;
                    httpResponse.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    httpResponse.getWriter().write("{\"result\":{\"status\":\"FAILURE\"}}");
                }));

        assertThat(response.getStatus()).isEqualTo(HttpServletResponse.SC_UNAUTHORIZED);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
    }

    @Test
    void springSecurityWritersWouldReplaceConfiguredHeaderValuesWithoutTheFilter() throws Exception {
        var securityWriters = new HeaderWriterFilter(List.of(
                new CacheControlHeadersWriter(),
                new ReferrerPolicyHeaderWriter(ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN)));
        var response = new MockHttpServletResponse();

        securityWriters.doFilter(request("/api/cashier/payments/start"), response, (rq, rs) -> {});

        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-cache, no-store, max-age=0, must-revalidate");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("same-origin");
    }

    @Test
    void rejectsInvalidRuleConfiguration() {
        assertThatThrownBy(() -> new ResponseHeaderProperties.Rule(List.of(), Map.of("Cache-Control", "no-store")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResponseHeaderProperties.Rule(
                        List.of("api/cashier/**"), Map.of("Cache-Control", "no-store")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResponseHeaderProperties.Rule(
                        List.of("/api/../secret"), Map.of("Cache-Control", "no-store")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResponseHeaderProperties.Rule(List.of("/api/**"), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResponseHeaderProperties.Rule(List.of("/api/**"), Map.of("Bad Header", "value")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () -> new ResponseHeaderProperties.Rule(List.of("/api/**"), Map.of("Cache-Control", "a\r\nb")))
                .isInstanceOf(IllegalArgumentException.class);
        var nullValue = new HashMap<String, String>();
        nullValue.put("Cache-Control", null);
        assertThatThrownBy(() -> new ResponseHeaderProperties.Rule(List.of("/api/**"), nullValue))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void assertHeaders(MockHttpServletRequest request, Map<String, String> expected) throws Exception {
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (rq, rs) -> {});
        assertThat(response.getHeaderNames()).containsExactlyInAnyOrderElementsOf(expected.keySet());
        expected.forEach((name, value) -> assertThat(response.getHeader(name)).isEqualTo(value));
    }
}
