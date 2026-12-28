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

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ApiPathMatcherTest {
    private final ApiPathMatcher matcher = new ApiPathMatcher();

    @Test
    void matchesWebAndInternalPathsOnlyAfterStrippingAWholeContextSegment() {
        assertThat(matcher.matches(request("/app/api/trades", "/app"), "/app/api/trades"))
                .isTrue();
        assertThat(matcher.matches(request("/application/api/trades", "/app"), "/application/api/trades"))
                .isFalse();
        assertThat(matcher.isInternal(request("/app/api/internal/check", "/app"), "/app/api/internal/check"))
                .isTrue();
        assertThat(matcher.isInternal(
                        request("/application/api/internal/check", "/app"), "/application/api/internal/check"))
                .isFalse();
    }

    private static MockHttpServletRequest request(String uri, String contextPath) {
        var request = new MockHttpServletRequest("POST", uri);
        request.setRequestURI(uri);
        request.setContextPath(contextPath);
        return request;
    }
}
