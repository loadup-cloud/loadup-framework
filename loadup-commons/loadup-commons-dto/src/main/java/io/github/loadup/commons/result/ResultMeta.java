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
package io.github.loadup.commons.result;

import io.github.loadup.commons.json.ToStringAsJson;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.Objects;

/**
 * Response metadata carrying the request id and response timestamp.
 *
 * @param requestId request identifier
 * @param timestamp response timestamp
 */
public record ResultMeta(String requestId, String timestamp) {

    public ResultMeta {}

    public static ResultMeta of(String requestId) {
        return new ResultMeta(requestId, LocalDateTime.now().toString());
    }

    public static ResultMeta of(String requestId, LocalDateTime timestamp) {
        return new ResultMeta(
                requestId,
                Objects.requireNonNullElseGet(timestamp, LocalDateTime::now).toString());
    }

    public static ResultMeta of(String requestId, Date timestamp) {
        if (timestamp == null) {
            return new ResultMeta(requestId, LocalDateTime.now().toString());
        }
        LocalDateTime localDateTime =
                timestamp.toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime();

        return new ResultMeta(requestId, localDateTime.toString());
    }

    @Override
    public String toString() {
        return ToStringAsJson.reflectionToString(this);
    }
}
