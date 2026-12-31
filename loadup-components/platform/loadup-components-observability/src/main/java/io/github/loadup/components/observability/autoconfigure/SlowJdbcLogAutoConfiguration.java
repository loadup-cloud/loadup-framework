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

import io.github.loadup.commons.log.LogUtil;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Role;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

/** Time Spring-managed JDBC operations without touching the SQL, parameters or result set. */
@AutoConfiguration
@ConditionalOnClass(JdbcTemplate.class)
@ConditionalOnProperty(name = "loadup.observability.slow-jdbc.enabled", matchIfMissing = true)
public class SlowJdbcLogAutoConfiguration {
    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    public Advisor slowJdbcLogAdvisor(Environment environment) {
        long threshold = Binder.get(environment)
                .bind("loadup.observability.slow-jdbc.threshold", Duration.class)
                .orElse(Duration.ofMillis(500))
                .toMillis();
        var pointcut = new StaticMethodMatcherPointcut() {
            @Override
            public boolean matches(Method method, Class<?> targetClass) {
                String name = method.getName();
                return name.startsWith("query")
                        || name.startsWith("update")
                        || name.startsWith("batchUpdate")
                        || name.equals("execute")
                        || name.equals("call");
            }
        };
        pointcut.setClassFilter(JdbcTemplate.class::isAssignableFrom);
        MethodInterceptor timing = invocation -> {
            long start = System.nanoTime();
            try {
                return invocation.proceed();
            } finally {
                long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                if (elapsed >= threshold) {
                    try {
                        LogUtil.getLogger(SlowJdbcLogAutoConfiguration.class)
                                .atWarn()
                                .addKeyValue("component", "database")
                                .addKeyValue("logType", "slow")
                                .addKeyValue("operation", invocation.getMethod().getName())
                                .addKeyValue("elapsedMs", elapsed)
                                .addKeyValue("thresholdMs", threshold)
                                .log("Slow JDBC operation");
                    } catch (RuntimeException ignored) {
                        // Preserve the original SQL result or failure.
                    }
                }
            }
        };
        return new DefaultPointcutAdvisor(pointcut, timing);
    }
}
