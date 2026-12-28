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
package io.github.loadup.components.http;

import io.github.loadup.commons.enums.CommonResultCodeEnum;
import io.github.loadup.commons.result.ResultCode;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** Maps validated remote business codes to local failure codes. */
@FunctionalInterface
public interface RemoteErrorMapper {
    Pattern REMOTE_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    ResultCode map(String remoteCode);

    static RemoteErrorMapper none() {
        return remoteCode -> null;
    }

    static RemoteErrorMapper of(Map<String, ResultCode> mappings) {
        Objects.requireNonNull(mappings, "mappings");
        Map<String, ResultCode> copy = new HashMap<>();
        mappings.forEach((remoteCode, localCode) -> {
            if (remoteCode == null
                    || !REMOTE_CODE.matcher(remoteCode).matches()
                    || CommonResultCodeEnum.SUCCESS.getCode().equals(remoteCode)) {
                throw new IllegalArgumentException("Invalid remote result code");
            }
            ResultCode.requireFailure(localCode);
            copy.put(remoteCode, localCode);
        });
        return copy::get;
    }
}
