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
package io.github.loadup.components.runtime.internalapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class InternalApiPathMatcherTest {

    @Test
    void defaultMatcherOnlyMatchesTheBuiltInInternalPrefixOnSegmentBoundaries() {
        var matcher = InternalApiPathMatcher.DEFAULT;
        assertThat(matcher.prefixes()).containsExactly("/api/internal");
        assertThat(matcher.matchesPath("/api/internal")).isTrue();
        assertThat(matcher.matchesPath("/api/internal/v1/payment")).isTrue();
        assertThat(matcher.matchesPath("/api/internal-extra")).isFalse();
        assertThat(matcher.matchesPath("/api/web/internal")).isFalse();
        assertThat(matcher.matchesPath("")).isFalse();
        assertThat(matcher.matchesPath(null)).isFalse();
        assertThat(matcher.matches(null, null)).isFalse();
    }

    @Test
    void configuredPrefixesAreNormalizedAndCombinedWithTheDefaultPrefix() {
        var matcher = new InternalApiPathMatcher(Arrays.asList(
                "/api/payment/operations/recovery/",
                null,
                " ",
                "/api/acquire/operations/recovery",
                "/api/payment/operations/recovery"));
        assertThat(matcher.prefixes())
                .containsExactly(
                        "/api/internal", "/api/payment/operations/recovery", "/api/acquire/operations/recovery");
        assertThat(matcher.matchesPath("/api/payment/operations/recovery")).isTrue();
        assertThat(matcher.matchesPath("/api/payment/operations/recovery/tasks"))
                .isTrue();
        assertThat(matcher.matchesPath("/api/payment/operations/recovery-tasks"))
                .isFalse();
        assertThat(matcher.matchesPath("/api/acquire/operations/recovery/tasks"))
                .isTrue();
        assertThat(matcher.matchesPath("/api/internal/v1/value")).isTrue();
    }

    @Test
    void contextPathIsStrippedOnlyAsACompleteLeadingSegment() {
        var matcher = new InternalApiPathMatcher(List.of("/api/payment/operations/recovery"));
        assertThat(matcher.matches("/context/api/internal/v1/value", "/context"))
                .isTrue();
        assertThat(matcher.matches("/context/api/payment/operations/recovery/tasks", "/context"))
                .isTrue();
        assertThat(matcher.matches("/context-extra/api/internal/v1/value", "/context"))
                .isFalse();
        assertThat(matcher.matches("/context", "/context")).isFalse();
        assertThat(matcher.matches("/api/internal/v1/value", "")).isTrue();
        assertThat(matcher.matches("/api/internal/v1/value", "/")).isTrue();
    }

    @Test
    void invalidConfiguredPrefixesFailFast() {
        for (String invalid : List.of("/api//internal", "/api/../internal", "api/internal", "/api/internal ")) {
            assertThatThrownBy(() -> new InternalApiPathMatcher(List.of(invalid)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Invalid internal path prefix");
        }
    }
}
