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
package io.github.loadup.components.extension.core;

import io.github.loadup.commons.log.LogUtil;
import io.github.loadup.components.extension.api.BizScenario;
import io.github.loadup.components.extension.api.ExtensionExecutor;
import io.github.loadup.components.extension.api.ExtensionNotFoundException;
import io.github.loadup.components.extension.api.IExtensionPoint;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Default extension executor. */
public final class DefaultExtensionExecutor implements ExtensionExecutor {
    private final ExtensionRegistry registry;

    public DefaultExtensionExecutor(ExtensionRegistry registry) {
        this.registry = registry;
    }

    @Override
    public <E extends IExtensionPoint, R> R execute(
            Class<E> extensionPointClass, BizScenario scenario, Function<E, R> action) {
        E extension = findBestMatch(extensionPointClass, scenario);
        LogUtil.debug(
                DefaultExtensionExecutor.class,
                "Executing extension {} for scenario {}",
                extension.getClass().getSimpleName(),
                scenario.getUniqueIdentity());
        return action.apply(extension);
    }

    @Override
    public <E extends IExtensionPoint, R> R execute(Class<E> extensionPointClass, Function<E, R> action) {
        return execute(extensionPointClass, requireContext(), action);
    }

    @Override
    public <E extends IExtensionPoint> void run(
            Class<E> extensionPointClass, BizScenario scenario, Consumer<E> action) {
        E extension = findBestMatch(extensionPointClass, scenario);
        LogUtil.debug(
                DefaultExtensionExecutor.class,
                "Run extension {} for scenario {}",
                extension.getClass().getSimpleName(),
                scenario.getUniqueIdentity());
        action.accept(extension);
    }

    @Override
    public <E extends IExtensionPoint> void run(Class<E> extensionPointClass, Consumer<E> action) {
        run(extensionPointClass, requireContext(), action);
    }

    @Override
    public <E extends IExtensionPoint> void executeAll(
            Class<E> extensionPointClass, BizScenario scenario, Consumer<E> action) {
        List<E> extensions = instances(extensionPointClass, registry.find(extensionPointClass, scenario));
        if (extensions.isEmpty()) {
            LogUtil.warn(
                    DefaultExtensionExecutor.class,
                    "No extensions found for scenario: {}",
                    scenario.getUniqueIdentity());
            return;
        }
        LogUtil.debug(
                DefaultExtensionExecutor.class,
                "Executing {} extensions for scenario {}",
                extensions.size(),
                scenario.getUniqueIdentity());
        extensions.forEach(action);
    }

    @Override
    public <E extends IExtensionPoint> void executeAll(
            Class<E> extensionPointClass, String bizCode, Consumer<E> action) {
        List<E> extensions = instances(extensionPointClass, registry.find(extensionPointClass, bizCode));
        if (extensions.isEmpty()) {
            LogUtil.warn(DefaultExtensionExecutor.class, "No extensions found for bizCode: {}", bizCode);
            return;
        }
        LogUtil.debug(
                DefaultExtensionExecutor.class, "Executing {} extensions for bizCode {}", extensions.size(), bizCode);
        extensions.forEach(action);
    }

    @Override
    public <E extends IExtensionPoint, R> List<R> collect(
            Class<E> extensionPointClass, BizScenario scenario, Function<E, R> action) {
        List<E> extensions = instances(extensionPointClass, registry.find(extensionPointClass, scenario));
        if (extensions.isEmpty()) {
            LogUtil.warn(
                    DefaultExtensionExecutor.class,
                    "No extensions found for scenario: {}",
                    scenario.getUniqueIdentity());
            return List.of();
        }
        LogUtil.debug(
                DefaultExtensionExecutor.class,
                "Collecting results from {} extensions for scenario {}",
                extensions.size(),
                scenario.getUniqueIdentity());
        return extensions.stream().map(action).collect(Collectors.toList());
    }

    @Override
    public <E extends IExtensionPoint, R> List<R> collect(
            Class<E> extensionPointClass, String bizCode, Function<E, R> action) {
        List<E> extensions = instances(extensionPointClass, registry.find(extensionPointClass, bizCode));
        if (extensions.isEmpty()) {
            LogUtil.warn(DefaultExtensionExecutor.class, "No extensions found for bizCode: {}", bizCode);
            return List.of();
        }
        LogUtil.debug(
                DefaultExtensionExecutor.class,
                "Collecting results from {} extensions for bizCode {}",
                extensions.size(),
                bizCode);
        return extensions.stream().map(action).collect(Collectors.toList());
    }

    private <E extends IExtensionPoint> E findBestMatch(Class<E> type, BizScenario scenario) {
        var candidates = registry.find(type, scenario.bizCode());
        if (candidates.isEmpty()) {
            throw new ExtensionNotFoundException();
        }
        var match = candidates.stream()
                .filter(entry -> entry.scenario().equals(scenario))
                .findFirst()
                .or(() -> candidates.stream()
                        .filter(entry -> Objects.equals(entry.scenario().useCase(), scenario.useCase()))
                        .findFirst())
                .orElse(candidates.getFirst());
        return type.cast(match.instance());
    }

    private static <E extends IExtensionPoint> List<E> instances(Class<E> type, List<ExtensionRegistration> entries) {
        return entries.stream().map(entry -> type.cast(entry.instance())).toList();
    }

    private BizScenario requireContext() {
        BizScenario scenario = BizContextHolder.get();
        if (scenario == null) {
            throw new IllegalStateException("No BizScenario found in current thread context. "
                    + "Pass a scenario explicitly or annotate the calling method with @BizScenario.");
        }
        return scenario;
    }
}
