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
package io.github.loadup.components.extension;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.loadup.components.extension.annotation.Extension;
import io.github.loadup.components.extension.api.ExtensionExecutor;
import io.github.loadup.components.extension.api.IExtensionPoint;
import io.github.loadup.components.extension.autoconfigure.ExtensionAutoConfiguration;
import io.github.loadup.components.extension.core.BizContextHolder;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.Advisor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

class ExtensionDiscoveryTest {

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void discoversInheritedExtensionPointsOnProxiesAndRetainsAdvice(boolean classProxy) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(ExtensionAutoConfiguration.class);
            context.registerBean(Greeting.class, () -> proxy(context, classProxy));
            context.registerBean(Unannotated.class);
            context.refresh();

            var executor = context.getBean(ExtensionExecutor.class);
            var scenario = io.github.loadup.components.extension.api.BizScenario.valueOf("retail");
            assertThat(executor.collect(Greeting.class, "retail", Greeting::greet))
                    .containsExactly("advised:retail");
            assertThat(executor.execute(Greeting.class, scenario, Greeting::greet))
                    .isEqualTo("advised:retail");
            assertThat(BizContextHolder.get()).isNull();

            try (var child = new AnnotationConfigApplicationContext()) {
                child.setParent(context);
                child.register(ExtensionAutoConfiguration.class);
                child.registerBean(InheritedGreeting.class);
                child.refresh();
                assertThat(executor.collect(Greeting.class, "retail", Greeting::greet))
                        .containsExactly("advised:retail");
            }
        }
    }

    private static Greeting proxy(AnnotationConfigApplicationContext context, boolean classProxy) {
        var factory = new ProxyFactory(new InheritedGreeting());
        factory.setProxyTargetClass(classProxy);
        factory.addAdvisor(context.getBean("bizScenarioAdvisor", Advisor.class));
        factory.addAdvice((MethodInterceptor) call -> "advised:" + call.proceed());
        return (Greeting) factory.getProxy();
    }

    public interface Greeting extends IExtensionPoint {
        String greet();
    }

    @Extension(bizCode = "retail")
    public static class BaseGreeting implements Greeting, Runnable {
        @Override
        public void run() {}

        @Override
        @io.github.loadup.components.extension.annotation.BizScenario(bizCode = "retail")
        public String greet() {
            return BizContextHolder.get().bizCode();
        }
    }

    public static class InheritedGreeting extends BaseGreeting {}

    public static class Unannotated implements Greeting {
        @Override
        public String greet() {
            return "ignored";
        }
    }
}
