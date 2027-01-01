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

import io.github.loadup.commons.enums.CommonResultCodeEnum;
import io.github.loadup.commons.error.CommonException;
import io.github.loadup.commons.log.DigestLog;
import io.github.loadup.commons.result.TechnicalResultCode;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.util.ClassUtils;

final class ServiceDigestInterceptor implements MethodInterceptor {
    private record Key(Class<?> type, Method method) {}

    private final ConcurrentHashMap<Key, DigestMetadata> cache = new ConcurrentHashMap<>();

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        DigestMetadata metadata;
        try {
            var key = new Key(ClassUtils.getUserClass(invocation.getThis()), invocation.getMethod());
            metadata = cache.computeIfAbsent(key, k -> DigestMetadata.resolve(k.type(), k.method()));
        } catch (RuntimeException ignored) {
            return invocation.proceed();
        }
        try (var log = DigestLog.open(ServiceDigestInterceptor.class, metadata.component(), metadata.operation())) {
            log.field("service", metadata.service()).field("method", metadata.operation());
            Object[] args = invocation.getArguments();
            metadata.inputs().forEach(item -> item.capture(args, null));
            try {
                Object result = invocation.proceed();
                log.success();
                metadata.outputs().forEach(item -> item.capture(args, result));
                return result;
            } catch (Throwable failure) {
                log.field("exceptionType", failure.getClass().getSimpleName());
                if (failure instanceof CommonException business && business.getResultCode() != null) {
                    var code = business.getResultCode();
                    boolean technical = code instanceof TechnicalResultCode
                            || CommonResultCodeEnum.SYS_ERROR.getCode().equals(code.getCode());
                    log.result(technical ? "SYS_FAILURE" : "BIZ_FAILURE", code.getCode());
                }
                throw failure;
            }
        }
    }
}
