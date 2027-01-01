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
package io.github.loadup.components.configcenter.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.loadup.components.configcenter.ConfigCenterListeners;
import io.github.loadup.components.configcenter.ConfigCenterProvider;
import io.github.loadup.components.configcenter.DefaultConfigCenterTemplate;
import io.github.loadup.components.configcenter.DynamicConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.mock.env.MockEnvironment;

class DynamicConfigBindingTest {
    private final ConfigCenterProvider provider = mock(ConfigCenterProvider.class);
    private final ConfigCenterListeners listeners = new ConfigCenterListeners();
    private final DynamicConfigBeanPostProcessor processor;

    DynamicConfigBindingTest() {
        var factory = new DefaultListableBeanFactory();
        factory.registerSingleton("provider", provider);
        factory.registerSingleton("flags", new Object());
        processor = new DynamicConfigBeanPostProcessor(
                factory.getBeanProvider(ConfigCenterProvider.class), new MockEnvironment());
        processor.setBeanFactory(factory);
        when(provider.subscribe(any(), any()))
                .thenAnswer(call -> listeners.subscribe(call.getArgument(0), call.getArgument(1)));
    }

    static class Flags {
        @DynamicConfig(value = "count", defaultValue = "5")
        volatile int count;

        final List<String> changes = new ArrayList<>();

        @DynamicConfig("label")
        private void label(String value) {
            changes.add(value);
        }
    }

    @Test
    void proxyUpdatesOncePerDistinctValueAndUnsubscribes() {
        var flags = new Flags();
        var proxy = new ProxyFactory(flags).getProxy();
        when(provider.getConfig("label")).thenReturn("a");
        assertThat(processor.postProcessAfterInitialization(proxy, "flags")).isSameAs(proxy);
        assertThat(flags.count).isEqualTo(5);
        listeners.dispatch("label", "a");
        listeners.dispatch("label", "b");
        listeners.dispatch("label", null);
        assertThat(flags.changes).containsExactly("a", "b", null);
        listeners.dispatch("count", "7");
        assertThat(flags.count).isEqualTo(7);
        processor.postProcessBeforeDestruction(proxy, "flags");
        processor.postProcessBeforeDestruction(proxy, "flags");
        assertThat(listeners.hasListeners("label")).isFalse();
        assertThat(listeners.hasListeners("count")).isFalse();
    }

    @Test
    void rejectsNonSingletonBeforeSubscribing() {
        var factory = mock(BeanFactory.class);
        processor.setBeanFactory(factory);
        assertThatThrownBy(() -> processor.postProcessAfterInitialization(new Flags(), "prototype"))
                .isInstanceOf(BeanCreationException.class)
                .hasMessageContaining("singleton");
        assertThat(listeners.hasListeners("count")).isFalse();
    }

    @Test
    void failedInitialCallbackRemovesAllRegistrations() {
        when(provider.getConfig("label")).thenThrow(new IllegalStateException("unavailable"));
        assertThatThrownBy(() -> processor.postProcessAfterInitialization(new Flags(), "flags"))
                .isInstanceOf(BeanCreationException.class);
        assertThat(listeners.hasListeners("count")).isFalse();
        assertThat(listeners.hasListeners("label")).isFalse();
    }

    static class Immutable {
        @DynamicConfig("k")
        final String value = "default";
    }

    static class Shared {
        @DynamicConfig("k")
        static volatile String value;
    }

    static class UnsafeField {
        @DynamicConfig("k")
        String value;
    }

    static class Blank {
        @DynamicConfig(" ")
        volatile String value;
    }

    static class StaticCallback {
        @DynamicConfig("k")
        static void set(String value) {}
    }

    static class Returning {
        @DynamicConfig("k")
        String set(String value) {
            return value;
        }
    }

    static class MissingArgument {
        @DynamicConfig("k")
        void set() {}
    }

    static class WrongArgument {
        @DynamicConfig("k")
        void set(int value) {}
    }

    @Test
    void rejectsUnsupportedTargetsBeforeStartingSubscriptions() {
        for (Object invalid : List.of(
                new Immutable(),
                new Shared(),
                new UnsafeField(),
                new Blank(),
                new StaticCallback(),
                new Returning(),
                new MissingArgument(),
                new WrongArgument())) {
            assertThatThrownBy(() -> processor.postProcessAfterInitialization(invalid, "flags"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("@DynamicConfig");
        }
    }

    @Test
    void unsubscribesIndependentlyAndCollectsMultipleFailures() {
        var template = new DefaultConfigCenterTemplate(provider);
        when(provider.getConfig("k")).thenReturn(null, "explicit");
        assertThat(template.getConfig("k", "default")).isEqualTo("default");
        assertThat(template.getConfig("k", "default")).isEqualTo("explicit");
        var attempts = new AtomicInteger();
        var first = new IllegalStateException("first");
        var second = new IllegalStateException("second");
        Runnable a = () -> {
            if (attempts.getAndIncrement() == 0) throw first;
        };
        Runnable b = () -> {
            if (attempts.getAndIncrement() == 1) throw second;
        };
        Mockito.doReturn(a, b).when(provider).subscribe(eq("k"), any());
        template.addListener("k", value -> {});
        template.addListener("k", value -> {});
        assertThatThrownBy(() -> template.removeListener("k")).isSameAs(first);
        assertThat(first.getSuppressed()).containsExactly(second);
        template.removeListener("k");
        template.removeListener("k");
        assertThat(attempts.get()).isEqualTo(4);
    }
}
