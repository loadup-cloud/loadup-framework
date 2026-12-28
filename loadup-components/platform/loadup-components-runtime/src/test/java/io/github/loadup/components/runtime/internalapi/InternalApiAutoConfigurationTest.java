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

import io.github.loadup.components.runtime.autoconfigure.InternalApiAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class InternalApiAutoConfigurationTest {
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(InternalApiAutoConfiguration.class));

    @Test
    void registersTheDefaultMatcherWhenNothingIsConfigured() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(InternalApiPathMatcher.class);
            assertThat(context.getBean(InternalApiPathMatcher.class).prefixes()).containsExactly("/api/internal");
        });
    }

    @Test
    void bindsConfiguredPrefixesIntoTheSharedMatcher() {
        runner.withPropertyValues(
                        "loadup.internal-api.path-prefixes[0]=/api/payment/operations/recovery/",
                        "loadup.internal-api.path-prefixes[1]=/api/acquire/operations/recovery")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var matcher = context.getBean(InternalApiPathMatcher.class);
                    assertThat(matcher.prefixes())
                            .containsExactly(
                                    "/api/internal",
                                    "/api/payment/operations/recovery",
                                    "/api/acquire/operations/recovery");
                    assertThat(matcher.matchesPath("/api/payment/operations/recovery/tasks"))
                            .isTrue();
                    assertThat(matcher.matchesPath("/api/web/value")).isFalse();
                });
    }

    @Test
    void invalidPrefixesFailStartup() {
        runner.withPropertyValues("loadup.internal-api.path-prefixes[0]=api//internal")
                .run(context -> assertThat(context).hasFailed());
    }
}
