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
package io.github.loadup.components.extension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.loadup.components.extension.api.BizScenario;
import io.github.loadup.components.extension.api.ExtensionNotFoundException;
import io.github.loadup.components.extension.api.IExtensionPoint;
import io.github.loadup.components.extension.core.BizContextHolder;
import io.github.loadup.components.extension.core.DefaultExtensionExecutor;
import io.github.loadup.components.extension.core.ExtensionRegistration;
import io.github.loadup.components.extension.core.ExtensionRegistry;
import io.github.loadup.components.extension.spi.ExtensionProvider;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExtensionExecutionContractTest {
    private static BizScenario scene(String useCase, String scenario) {
        return BizScenario.valueOf("retail", useCase, scenario);
    }

    private static ExtensionRegistry catalog() {
        var spi = new ExtensionProvider() {
            public Class<? extends IExtensionPoint> getExtensionType() {
                return Greeting.class;
            }

            public String getBizCode() {
                return "spi";
            }

            public IExtensionPoint createExtension() {
                return (Greeting) () -> "spi";
            }
        };
        var registry = new ExtensionRegistry();
        registry.replace(List.of(
                new ExtensionRegistration(Greeting.class, new Mobile(), scene("checkout", "mobile"), 1),
                new ExtensionRegistration(Greeting.class, new Secondary(), scene("checkout", "mobile"), 2),
                new ExtensionRegistration(Greeting.class, new Web(), scene("checkout", "web"), 3),
                new ExtensionRegistration(Greeting.class, new Default(), scene("default", "default"), 10),
                new ExtensionRegistration(Other.class, new OtherImpl(), scene("default", "default"), 0),
                ExtensionRegistration.from(spi)));
        return registry;
    }

    @Test
    void exactMatchWinsThenUseCaseThenBusinessAndPriorityBreaksTies() {
        var executor = new DefaultExtensionExecutor(catalog());
        assertThat(executor.execute(Greeting.class, scene("checkout", "mobile"), Greeting::text))
                .isEqualTo("mobile");
        assertThat(executor.execute(Greeting.class, scene("checkout", "unknown"), Greeting::text))
                .isEqualTo("mobile");
        assertThat(executor.execute(Greeting.class, scene("unknown", "unknown"), Greeting::text))
                .isEqualTo("mobile");
        assertThatThrownBy(() -> executor.execute(Greeting.class, BizScenario.valueOf("absent"), Greeting::text))
                .isInstanceOf(ExtensionNotFoundException.class);
        assertThatThrownBy(() -> executor.execute(Unregistered.class, scene("checkout", "mobile"), value -> value))
                .isInstanceOf(ExtensionNotFoundException.class);
    }

    @Test
    void bulkExecutionIsExactForScenarioAndFiltersOtherInterfacesForBusiness() {
        var executor = new DefaultExtensionExecutor(catalog());
        List<String> expected = List.of("mobile", "secondary");
        assertThat(executor.collect(Greeting.class, scene("checkout", "mobile"), Greeting::text))
                .isEqualTo(expected);
        List<String> seen = new ArrayList<>();
        executor.executeAll(Greeting.class, scene("checkout", "mobile"), greeting -> seen.add(greeting.text()));
        assertThat(seen).isEqualTo(expected);
        assertThat(executor.collect(Greeting.class, "retail", Greeting::text))
                .containsExactly("mobile", "secondary", "web", "default");
        seen.clear();
        executor.executeAll(Greeting.class, "retail", greeting -> seen.add(greeting.text()));
        assertThat(seen).containsExactly("mobile", "secondary", "web", "default");
        executor.executeAll(Greeting.class, "absent", greeting -> {
            throw new AssertionError();
        });
        executor.executeAll(Greeting.class, scene("unknown", "unknown"), greeting -> {
            throw new AssertionError();
        });
        assertThat(executor.collect(Greeting.class, "absent", Greeting::text)).isEmpty();
        assertThat(executor.collect(Greeting.class, scene("unknown", "unknown"), Greeting::text))
                .isEmpty();
    }

    @Test
    void contextOverloadsAndUserFailuresPreserveTheirContracts() {
        var executor = new DefaultExtensionExecutor(catalog());
        assertThatThrownBy(() -> executor.execute(Greeting.class, Greeting::text))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> executor.run(Greeting.class, greeting -> {}))
                .isInstanceOf(IllegalStateException.class);
        BizContextHolder.set(scene("checkout", "mobile"));
        try {
            assertThat(executor.execute(Greeting.class, Greeting::text)).isEqualTo("mobile");
            List<String> seen = new ArrayList<>();
            executor.run(Greeting.class, greeting -> seen.add(greeting.text()));
            executor.run(Greeting.class, scene("checkout", "web"), greeting -> seen.add(greeting.text()));
            assertThat(seen).containsExactly("mobile", "web");
            var failure = new IllegalStateException("synthetic extension failure");
            assertThatThrownBy(() -> executor.execute(Greeting.class, greeting -> {
                        throw failure;
                    }))
                    .isSameAs(failure);
        } finally {
            BizContextHolder.clear();
        }
    }

    @Test
    void replacesPreviousRegistrationsAndUsesOnlyTheDeclaredExtensionPoint() {
        var registry = catalog();
        var executor = new DefaultExtensionExecutor(registry);
        assertThat(executor.execute(Greeting.class, BizScenario.valueOf("spi", "default", "default"), Greeting::text))
                .isEqualTo("spi");

        var both = new Both();
        registry.replace(List.of(new ExtensionRegistration(Greeting.class, both, scene("checkout", "mobile"), 0)));

        assertThat(executor.collect(Greeting.class, "retail", Greeting::text)).containsExactly("both");
        assertThat(executor.collect(Other.class, "retail", Object::toString)).isEmpty();
        assertThat(executor.collect(Greeting.class, "spi", Greeting::text)).isEmpty();
    }

    @Test
    void rejectsRegistrationsWithoutACallableDeclaredPoint() {
        var scenario = scene("checkout", "mobile");
        assertThatThrownBy(() -> new ExtensionRegistration(Greeting.class, new OtherImpl(), scenario, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExtensionRegistration(Mobile.class, new Mobile(), scenario, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExtensionRegistration(IExtensionPoint.class, new Mobile(), scenario, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    static class Both implements Greeting, Other {
        public String text() {
            return "both";
        }
    }

    public interface Greeting extends IExtensionPoint {
        String text();
    }

    public interface Other extends IExtensionPoint {}

    public interface Unregistered extends IExtensionPoint {}

    public static class Mobile implements Greeting {
        public String text() {
            return "mobile";
        }
    }

    public static class Secondary implements Greeting {
        public String text() {
            return "secondary";
        }
    }

    public static class Web implements Greeting {
        public String text() {
            return "web";
        }
    }

    public static class Default implements Greeting {
        public String text() {
            return "default";
        }
    }

    public static class OtherImpl implements Other, Runnable {
        public void run() {}
    }
}
