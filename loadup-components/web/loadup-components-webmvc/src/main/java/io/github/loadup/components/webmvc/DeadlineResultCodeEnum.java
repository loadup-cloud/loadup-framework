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

import io.github.loadup.commons.enums.ResultStatusEnum;
import io.github.loadup.commons.result.ResultCode;

/** Request-entry failures for an invalid or expired propagated call deadline. */
public enum DeadlineResultCodeEnum implements ResultCode {
    HTTP_DEADLINE_INVALID("HTTP_DEADLINE_INVALID", "Call deadline header is malformed or out of range"),
    HTTP_DEADLINE_EXCEEDED("HTTP_DEADLINE_EXCEEDED", "Call deadline has already expired");

    private final String code;
    private final String message;

    DeadlineResultCodeEnum(String code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override
    public String getCode() {
        return code;
    }

    @Override
    public String getStatus() {
        return ResultStatusEnum.FAIL.getCode();
    }

    @Override
    public String getMessage() {
        return message;
    }

    public int httpStatus() {
        return this == HTTP_DEADLINE_EXCEEDED ? 503 : 400;
    }
}
