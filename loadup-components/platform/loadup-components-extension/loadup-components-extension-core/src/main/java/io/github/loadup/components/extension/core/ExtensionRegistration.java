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
package io.github.loadup.components.extension.core;

import io.github.loadup.components.extension.api.BizScenario;
import io.github.loadup.components.extension.api.IExtensionPoint;
import io.github.loadup.components.extension.spi.ExtensionProvider;
import java.util.Objects;

/** A callable instance registered for a declared extension point and scenario. */
public record ExtensionRegistration(
        Class<? extends IExtensionPoint> type, IExtensionPoint instance, BizScenario scenario, int priority) {

    public ExtensionRegistration {
        Objects.requireNonNull(type, "Extension point type");
        Objects.requireNonNull(scenario, "Extension scenario");
        if (!type.isInterface() || type == IExtensionPoint.class || !type.isInstance(instance)) {
            throw new IllegalArgumentException(
                    "Extension instance does not implement the declared point " + type.getName());
        }
    }

    public static ExtensionRegistration from(ExtensionProvider provider) {
        return new ExtensionRegistration(
                provider.getExtensionType(),
                provider.createExtension(),
                BizScenario.valueOf(provider.getBizCode(), provider.getUseCase(), provider.getScenario()),
                provider.getPriority());
    }
}
