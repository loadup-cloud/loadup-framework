/*
 * Copyright (C) 2027 LoadUp Cloud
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.junit.jupiter.api.Test;
import org.springframework.aop.PointcutAdvisor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

class SlowJdbcAdvisorTest {
    @Test
    void scopesAdviceAndPreservesSuccessAndFailure() throws Throwable {
        for (String threshold : new String[] {"0ms", "1h"}) {
            var advisor = (PointcutAdvisor) new SlowJdbcLogAutoConfiguration()
                    .slowJdbcLogAdvisor(
                            new MockEnvironment().withProperty("loadup.observability.slow-jdbc.threshold", threshold));
            var pointcut = advisor.getPointcut();
            assertTrue(pointcut.getClassFilter().matches(JdbcTemplate.class));
            assertFalse(pointcut.getClassFilter().matches(String.class));
            for (String name : List.of("queryForObject", "update", "batchUpdate", "execute", "call", "getDataSource")) {
                var method = Arrays.stream(JdbcTemplate.class.getMethods())
                        .filter(m -> m.getName().equals(name))
                        .findFirst()
                        .orElseThrow();
                assertEquals(
                        !name.equals("getDataSource"),
                        pointcut.getMethodMatcher().matches(method, JdbcTemplate.class));
            }
            var call = mock(MethodInvocation.class);
            when(call.getMethod()).thenReturn(JdbcTemplate.class.getMethod("execute", String.class));
            var failure = new IllegalStateException();
            when(call.proceed()).thenReturn(1).thenThrow(failure);
            var timing = (MethodInterceptor) advisor.getAdvice();
            assertEquals(1, timing.invoke(call));
            assertSame(failure, assertThrows(IllegalStateException.class, () -> timing.invoke(call)));
        }
    }
}
