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

import io.github.loadup.components.extension.api.BizScenario;
import io.github.loadup.components.extension.api.IExtensionPoint;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Builds an immutable routing index before exposing the new registrations. */
public final class ExtensionRegistry {
    private volatile Map<BusinessKey, List<ExtensionRegistration>> registrations = Map.of();

    public void replace(List<ExtensionRegistration> extensions) {
        Map<BusinessKey, List<ExtensionRegistration>> next = new HashMap<>();
        for (ExtensionRegistration extension : extensions) {
            var key = new BusinessKey(extension.type(), extension.scenario().bizCode());
            next.computeIfAbsent(key, ignored -> new ArrayList<>()).add(extension);
        }
        next.replaceAll((key, entries) -> entries.stream()
                .sorted(Comparator.comparingInt(ExtensionRegistration::priority))
                .toList());
        registrations = Map.copyOf(next);
    }

    List<ExtensionRegistration> find(Class<? extends IExtensionPoint> type, String bizCode) {
        return registrations.getOrDefault(new BusinessKey(type, bizCode), List.of());
    }

    List<ExtensionRegistration> find(Class<? extends IExtensionPoint> type, BizScenario scenario) {
        return find(type, scenario.bizCode()).stream()
                .filter(entry -> entry.scenario().equals(scenario))
                .toList();
    }

    private record BusinessKey(Class<? extends IExtensionPoint> type, String bizCode) {}
}
