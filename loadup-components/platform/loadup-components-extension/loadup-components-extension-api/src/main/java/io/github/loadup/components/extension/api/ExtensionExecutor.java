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
package io.github.loadup.components.extension.api;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** Selects and invokes business extensions. A lower priority value wins within the same match level. */
public interface ExtensionExecutor {
    <E extends IExtensionPoint, R> R execute(Class<E> type, BizScenario scenario, Function<E, R> action);

    <E extends IExtensionPoint, R> R execute(Class<E> type, Function<E, R> action);

    <E extends IExtensionPoint> void run(Class<E> type, BizScenario scenario, Consumer<E> action);

    <E extends IExtensionPoint> void run(Class<E> type, Consumer<E> action);

    <E extends IExtensionPoint> void executeAll(Class<E> type, BizScenario scenario, Consumer<E> action);

    <E extends IExtensionPoint> void executeAll(Class<E> type, String bizCode, Consumer<E> action);

    <E extends IExtensionPoint, R> List<R> collect(Class<E> type, BizScenario scenario, Function<E, R> action);

    <E extends IExtensionPoint, R> List<R> collect(Class<E> type, String bizCode, Function<E, R> action);
}
