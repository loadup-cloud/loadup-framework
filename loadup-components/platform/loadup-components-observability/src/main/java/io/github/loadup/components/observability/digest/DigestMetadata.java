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
package io.github.loadup.components.observability.digest;

import io.github.loadup.commons.json.DiagnosticHidden;
import io.github.loadup.commons.log.DigestLog;
import io.github.loadup.commons.log.annotation.ServiceDigest;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.BeanUtils;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;

/** Resolve annotation precedence and compile property paths once per target method. */
record DigestMetadata(
        String component, String service, String operation, List<Selection> inputs, List<Selection> outputs) {
    static DigestMetadata resolve(Class<?> target, Method method) {
        Method implementation = ClassUtils.getMostSpecificMethod(method, target);
        Class<?> contract = target;
        Method api = implementation;
        for (Class<?> candidate : ClassUtils.getAllInterfacesForClass(target)) {
            Method declared = ReflectionUtils.findMethod(candidate, method.getName(), method.getParameterTypes());
            if (declared != null
                    && (AnnotatedElementUtils.hasAnnotation(candidate, ServiceDigest.class)
                            || AnnotatedElementUtils.hasAnnotation(declared, ServiceDigest.class))) {
                contract = candidate;
                api = declared;
                break;
            }
        }
        var type = AnnotatedElementUtils.findMergedAnnotation(target, ServiceDigest.class);
        var local = AnnotatedElementUtils.findMergedAnnotation(implementation, ServiceDigest.class);
        if (local == null) local = AnnotatedElementUtils.findMergedAnnotation(api, ServiceDigest.class);
        String name = contract.getSimpleName().replaceFirst("(Facade|Service)?Impl$|Facade$|Service$", "");
        if (name.isBlank()) name = contract.getSimpleName();
        String operation = method.getName();
        String component = "service";
        if (type != null) {
            if (!type.service().isBlank()) name = type.service();
            if (!type.operation().isBlank()) operation = type.operation();
            if (!type.component().isBlank()) component = type.component();
        }
        if (local != null) {
            if (!local.service().isBlank()) name = local.service();
            if (!local.operation().isBlank()) operation = local.operation();
            if (!local.component().isBlank()) component = local.component();
        }
        var config = local == null ? type : local;
        return new DigestMetadata(
                "channel".equals(component) ? "channel" : "service",
                name,
                operation,
                config == null ? List.of() : select(api, config.request(), true),
                config == null ? List.of() : select(api, config.response(), false));
    }

    private static List<Selection> select(Method method, String[] selectors, boolean input) {
        List<Selection> selections = new ArrayList<>();
        for (String selector : selectors) {
            String[] parts = selector.split("=", 2);
            String[] path = parts[parts.length - 1].split("\\.", -1);
            String alias = parts.length == 2 ? parts[0] : path[path.length - 1];
            if (!DigestLog.allowed(alias) || path.length > 5 || selections.size() >= 20) continue;
            Class<?> type = method.getReturnType();
            int index = -1;
            if (input) {
                var parameters = method.getParameters();
                for (int i = 0; i < parameters.length; i++) {
                    if (path[0].equals("p" + i) || path[0].equals(parameters[i].getName())) index = i;
                }
                if (index < 0 || !DigestLog.allowed(parameters[index].getName())) continue;
                type = parameters[index].getType();
            }
            List<Method> chain = new ArrayList<>();
            for (int i = input ? 1 : 0; i < path.length; i++) {
                Method reader = reader(type, path[i]);
                if (reader == null) break;
                chain.add(reader);
                type = reader.getReturnType();
            }
            if (chain.size() == path.length - (input ? 1 : 0)) selections.add(new Selection(alias, index, chain));
        }
        return List.copyOf(selections);
    }

    private static Method reader(Class<?> type, String field) {
        if (!DigestLog.allowed(field)) return null;
        var declared = ReflectionUtils.findField(type, field);
        if (declared == null
                || Modifier.isStatic(declared.getModifiers())
                || declared.isAnnotationPresent(DiagnosticHidden.class)) return null;
        if (type.isRecord()) {
            for (var item : type.getRecordComponents()) {
                if (item.getName().equals(field) && !item.isAnnotationPresent(DiagnosticHidden.class)) {
                    return item.getAccessor();
                }
            }
            return null;
        }
        var property = BeanUtils.getPropertyDescriptor(type, field);
        return property == null ? null : property.getReadMethod();
    }

    record Selection(String alias, int index, List<Method> chain) {
        void capture(Object[] args, Object result) {
            try {
                Object value = index < 0 ? result : args[index];
                for (Method method : chain) {
                    if (value == null) return;
                    value = method.invoke(value);
                }
                if (index < 0) DigestLog.response(alias, value);
                else DigestLog.request(alias, value);
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // A failing getter must not change the call or expose an object through a fallback.
            }
        }
    }
}
