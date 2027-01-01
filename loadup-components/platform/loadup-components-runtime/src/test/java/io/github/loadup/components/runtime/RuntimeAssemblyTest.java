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
package io.github.loadup.components.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.loadup.commons.json.JsonUtil;
import io.github.loadup.components.runtime.config.InternalApiPathProperties;
import io.github.loadup.components.runtime.context.ApplicationContextUtils;
import io.github.loadup.components.runtime.context.autoconfigure.RuntimeContextAutoConfiguration;
import io.github.loadup.components.runtime.deadline.DeadlineContext;
import io.github.loadup.components.runtime.http.RequestPaths;
import io.github.loadup.components.runtime.json.autoconfigure.JsonAutoConfiguration;
import io.github.loadup.components.runtime.logging.LoadupLogProperties;
import io.github.loadup.components.runtime.logging.autoconfigure.LoadupLogAutoConfiguration;
import java.time.Duration;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.json.JsonMapper;

class RuntimeAssemblyTest {
    @Test
    void configuresNonWebJsonWithoutReplacingTheCommonsMapper() {
        var commonsMapper = JsonUtil.getObjectMapper();
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JsonAutoConfiguration.class, JacksonAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(JsonMapper.class);
                    var mapper = context.getBean(JsonMapper.class);
                    assertThat(mapper).isNotSameAs(commonsMapper);
                    assertThat(mapper.writeValueAsString(LocalDate.of(2026, 11, 4)))
                            .isEqualTo("\"2026-11-04\"");
                    assertThat(JsonUtil.getObjectMapper()).isSameAs(commonsMapper);
                });
    }

    @Test
    void registersTheContextUtilityWithoutComponentScanning() {
        new ApplicationContextRunner()
                .withBean("direct", Integer.class, () -> 42)
                .withBean("sampleImpl", String.class, () -> "value")
                .withConfiguration(AutoConfigurations.of(RuntimeContextAutoConfiguration.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(ApplicationContextUtils.class);
                    assertThat(ApplicationContextUtils.getEnvironment()).isSameAs(context.getEnvironment());
                    assertThat(ApplicationContextUtils.getBean("sample")).isEqualTo("value");
                    assertThat(ApplicationContextUtils.getBean("sampleImpl")).isEqualTo("value");
                    assertThat(ApplicationContextUtils.getBean("sampleImpl", String.class))
                            .isEqualTo("value");
                    assertThat(ApplicationContextUtils.containsBean("sampleImpl"))
                            .isTrue();
                    assertThat(ApplicationContextUtils.getBeanDefinitionNames()).contains("sampleImpl");
                    assertThat(ApplicationContextUtils.getAliases("sampleImpl")).isEmpty();
                    assertThat(ApplicationContextUtils.getType("sampleImpl")).isEqualTo(String.class);
                    assertThat(ApplicationContextUtils.isSingleton("sampleImpl"))
                            .isTrue();
                    assertThatThrownBy(() -> ApplicationContextUtils.getBean("missing"))
                            .isInstanceOf(NoSuchBeanDefinitionException.class);
                    assertThat(ApplicationContextUtils.getBean("direct")).isEqualTo(42);
                    assertThat(ApplicationContextUtils.getBean("sample", String.class))
                            .isEqualTo("value");
                });
        assertThat(ApplicationContextUtils.getApplicationContext()).isNull();
        assertThatThrownBy(ApplicationContextUtils::getEnvironment).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void bindsLoggingPatternsAndTraceFlag() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(LoadupLogAutoConfiguration.class))
                .withPropertyValues(
                        "loadup.log.enabled=true",
                        "loadup.log.include-trace-context=false",
                        "loadup.log.console-pattern=console",
                        "loadup.log.file-pattern=file")
                .run(ctx -> {
                    var settings = ctx.getBean(LoadupLogProperties.class);
                    assertThat(settings.isEnabled()).isTrue();
                    assertThat(settings.isIncludeTraceContext()).isFalse();
                    assertThat(settings.getConsolePattern()).isEqualTo("console");
                    assertThat(settings.getFilePattern()).isEqualTo("file");
                });
    }

    @Test
    void handlesAbsentPathsAndInvalidBudgets() {
        var settings = new InternalApiPathProperties();
        settings.setPathPrefixes(null);
        assertThat(settings.getPathPrefixes()).isEmpty();
        assertThat(RequestPaths.withinApplication("", null)).isEqualTo("/");
        assertThat(RequestPaths.withinApplication("/orders", "/")).isEqualTo("/orders");
        assertThatThrownBy(() -> DeadlineContext.limitFromBudget(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DeadlineContext.limitFromBudget(Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DeadlineContext.limitFromBudget(Duration.ofMillis(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DeadlineContext.limitFromBudget(Duration.ofSeconds(Long.MAX_VALUE)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
