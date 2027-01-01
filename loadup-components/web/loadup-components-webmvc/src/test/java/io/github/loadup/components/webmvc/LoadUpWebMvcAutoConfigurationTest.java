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
import static org.mockito.Mockito.mock;

import io.github.loadup.components.observability.ApiResultMetrics;
import io.github.loadup.components.runtime.autoconfigure.InternalApiAutoConfiguration;
import io.github.loadup.components.webmvc.autoconfigure.LoadUpWebMvcAutoConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.boot.webmvc.error.ErrorAttributes;
import org.springframework.core.Ordered;

class LoadUpWebMvcAutoConfigurationTest {

    @Test
    void registersTheCallDeadlineFilterForAllRequestDispatches() {
        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        JacksonAutoConfiguration.class,
                        HttpMessageConvertersAutoConfiguration.class,
                        InternalApiAutoConfiguration.class,
                        LoadUpWebMvcAutoConfiguration.class,
                        WebMvcAutoConfiguration.class))
                .withPropertyValues("loadup.webmvc.request-body.max-size=1MB")
                .withBean(ErrorAttributes.class, () -> mock(ErrorAttributes.class))
                .withBean(ApiResultMetrics.class, () -> new ApiResultMetrics(new SimpleMeterRegistry()))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(RequestBodyLimitAdvice.class);
                    FilterRegistrationBean<?> registration =
                            context.getBean("loadUpCallDeadlineFilter", FilterRegistrationBean.class);
                    assertThat(registration.getFilter()).isInstanceOf(CallDeadlineFilter.class);
                    assertThat(registration.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 6);
                    assertThat(registration.getUrlPatterns()).containsExactly("/*");
                    assertThat(registration.isAsyncSupported()).isTrue();
                    assertThat(registration.determineDispatcherTypes())
                            .containsExactlyInAnyOrder(
                                    DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
                });
    }

    @Test
    void nonServletRuntimeDoesNotRegisterTheCallDeadlineFilter() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(LoadUpWebMvcAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean("loadUpCallDeadlineFilter");
                });
    }
}
