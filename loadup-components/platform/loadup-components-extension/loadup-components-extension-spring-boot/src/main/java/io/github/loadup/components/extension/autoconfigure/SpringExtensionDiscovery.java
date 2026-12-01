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
package io.github.loadup.components.extension.autoconfigure;

import io.github.loadup.components.extension.annotation.Extension;
import io.github.loadup.components.extension.api.BizScenario;
import io.github.loadup.components.extension.api.IExtensionPoint;
import io.github.loadup.components.extension.core.ExtensionRegistration;
import io.github.loadup.components.extension.core.ExtensionRegistry;
import io.github.loadup.components.extension.spi.ExtensionProvider;
import java.util.ArrayList;
import java.util.List;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;

final class SpringExtensionDiscovery implements ApplicationListener<ContextRefreshedEvent> {
    private final ApplicationContext context;
    private final ExtensionRegistry registry;

    SpringExtensionDiscovery(ApplicationContext context, ExtensionRegistry registry) {
        this.context = context;
        this.registry = registry;
    }

    @Override
    public void onApplicationEvent(ContextRefreshedEvent event) {
        if (event.getApplicationContext() != context || context.getParent() != null) {
            return;
        }
        var registrations = new ArrayList<ExtensionRegistration>();
        context.getBeansOfType(IExtensionPoint.class).values().forEach(bean -> addAnnotated(bean, registrations));
        context.getBeansOfType(ExtensionProvider.class)
                .values()
                .forEach(provider -> registrations.add(ExtensionRegistration.from(provider)));
        registry.replace(registrations);
    }

    private static void addAnnotated(IExtensionPoint bean, List<ExtensionRegistration> registrations) {
        Class<?> target = AopProxyUtils.ultimateTargetClass(bean);
        Extension metadata = AnnotatedElementUtils.findMergedAnnotation(target, Extension.class);
        if (metadata == null) {
            return;
        }
        var scenario = BizScenario.valueOf(metadata.bizCode(), metadata.useCase(), metadata.scenario());
        for (Class<?> type : ClassUtils.getAllInterfacesForClassAsSet(target)) {
            if (type != IExtensionPoint.class
                    && IExtensionPoint.class.isAssignableFrom(type)
                    && type.isInstance(bean)) {
                registrations.add(new ExtensionRegistration(
                        type.asSubclass(IExtensionPoint.class), bean, scenario, metadata.priority()));
            }
        }
    }
}
