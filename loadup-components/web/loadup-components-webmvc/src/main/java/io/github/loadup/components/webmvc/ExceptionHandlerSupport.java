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
package io.github.loadup.components.webmvc;

import io.github.loadup.commons.enums.CommonResultCodeEnum;
import io.github.loadup.commons.error.CommonException;
import io.github.loadup.commons.log.LogUtil;
import io.github.loadup.commons.result.ResultCode;
import java.util.function.Predicate;

final class ExceptionHandlerSupport {
    private ExceptionHandlerSupport() {}

    static CommonException findCommonException(Throwable failure) {
        return findCommonException(failure, code -> true);
    }

    static CommonException findCommonException(Throwable failure, Predicate<ResultCode> match) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 16; depth++, cause = cause.getCause()) {
            if (cause instanceof CommonException business && match.test(business.getResultCode())) {
                return business;
            }
        }
        return null;
    }

    // Security filters own authentication and access-denied protocol responses.
    // Detect the base types without making Spring Security a mandatory dependency.
    static boolean isSecurityFailure(Exception failure) {
        for (Class<?> type = failure.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getName().equals("org.springframework.security.access.AccessDeniedException")
                    || type.getName().equals("org.springframework.security.core.AuthenticationException")) {
                return true;
            }
        }
        return false;
    }

    static void logCodedFailure(Class<?> logger, String message, CommonException failure) {
        if (failure.getCause() != null || CommonResultCodeEnum.SYS_ERROR.equals(failure.getResultCode())) {
            LogUtil.error(
                    logger,
                    message,
                    failure.getResultCode().getCode(),
                    failure.getCause() == null
                            ? "none"
                            : failure.getCause().getClass().getName());
        }
    }
}
