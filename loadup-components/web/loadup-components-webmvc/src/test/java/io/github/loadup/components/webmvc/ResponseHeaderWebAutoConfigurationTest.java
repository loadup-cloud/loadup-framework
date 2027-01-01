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

import io.github.loadup.components.webmvc.autoconfigure.ResponseHeaderWebAutoConfiguration;
import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.core.Ordered;

class ResponseHeaderWebAutoConfigurationTest {

    @Test
    void registersTheResponseHeaderFilterBeforeTheSecurityChainForAllDispatches() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ResponseHeaderWebAutoConfiguration.class))
                .withPropertyValues(
                        "loadup.webmvc.response-headers.rules[0].paths[0]=/api/cashier/**",
                        "loadup.webmvc.response-headers.rules[0].paths[1]=/api/acquire/**",
                        "loadup.webmvc.response-headers.rules[0].headers[Cache-Control]=no-store",
                        "loadup.webmvc.response-headers.rules[0].headers[Referrer-Policy]=no-referrer")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var properties = context.getBean(ResponseHeaderProperties.class);
                    assertThat(properties.rules()).hasSize(1);
                    assertThat(properties.rules().getFirst().paths())
                            .containsExactly("/api/cashier/**", "/api/acquire/**");
                    assertThat(properties.rules().getFirst().headers())
                            .containsEntry("Cache-Control", "no-store")
                            .containsEntry("Referrer-Policy", "no-referrer");
                    FilterRegistrationBean<?> registration =
                            context.getBean("loadUpResponseHeaderFilter", FilterRegistrationBean.class);
                    assertThat(registration.getFilter()).isInstanceOf(ResponseHeaderFilter.class);
                    assertThat(registration.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 4);
                    assertThat(registration.getOrder()).isLessThan(-100);
                    assertThat(registration.getUrlPatterns()).containsExactly("/*");
                    assertThat(registration.isAsyncSupported()).isTrue();
                    assertThat(registration.determineDispatcherTypes())
                            .containsExactlyInAnyOrder(
                                    DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
                });
    }

    @Test
    void noRulesLeavesTheHostUnchanged() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ResponseHeaderWebAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ResponseHeaderProperties.class).rules())
                            .isEmpty();
                    assertThat(context).hasBean("loadUpResponseHeaderFilter");
                });
    }

    @Test
    void rejectsInvalidRulesDuringBinding() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ResponseHeaderWebAutoConfiguration.class))
                .withPropertyValues(
                        "loadup.webmvc.response-headers.rules[0].paths[0]=api/cashier/**",
                        "loadup.webmvc.response-headers.rules[0].headers[Cache-Control]=no-store")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void nonServletRuntimeDoesNotRegisterAWebFilter() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ResponseHeaderWebAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean("loadUpResponseHeaderFilter");
                });
    }
}
