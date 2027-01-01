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
package io.github.loadup.components.runtime.context;

import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.core.env.Environment;

/** Exposes the application context to framework code. */
public class ApplicationContextUtils implements ApplicationContextAware, DisposableBean {

    private static final AtomicReference<ApplicationContext> CURRENT = new AtomicReference<>();
    private ApplicationContext owner;

    public static ApplicationContext getApplicationContext() {
        return CURRENT.get();
    }

    /**
     * @throws BeansException
     */
    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        owner = applicationContext;
        CURRENT.set(applicationContext);
    }

    @Override
    public void destroy() {
        CURRENT.compareAndSet(owner, null);
        owner = null;
    }

    private static ApplicationContext current() {
        ApplicationContext context = CURRENT.get();
        if (context == null) throw new IllegalStateException("No active application context");
        return context;
    }

    private static String beanName(ApplicationContext context, String name) {
        if (!name.endsWith("Impl") && !context.containsBean(name) && context.containsBean(name + "Impl")) {
            return name + "Impl";
        }
        return name;
    }

    public static Environment getEnvironment() {
        return current().getEnvironment();
    }

    /**
     * @throws BeansException
     */
    public static Object getBean(String name) throws BeansException {
        var context = current();
        return context.getBean(beanName(context, name));
    }

    public static String[] getBeanDefinitionNames() {
        return current().getBeanDefinitionNames();
    }

    /**
     * @throws BeansException
     */
    public static <T> T getBean(String name, Class<T> requiredType) throws BeansException {
        var context = current();
        return context.getBean(beanName(context, name), requiredType);
    }

    public static boolean containsBean(String name) {
        return current().containsBean(name);
    }

    /**
     * @throws NoSuchBeanDefinitionException
     */
    public static boolean isSingleton(String name) throws NoSuchBeanDefinitionException {
        return current().isSingleton(name);
    }

    /**
     * @throws NoSuchBeanDefinitionException
     */
    public static Class<?> getType(String name) throws NoSuchBeanDefinitionException {
        return current().getType(name);
    }

    /**
     * @throws NoSuchBeanDefinitionException
     */
    public static String[] getAliases(String name) throws NoSuchBeanDefinitionException {
        return current().getAliases(name);
    }
}
