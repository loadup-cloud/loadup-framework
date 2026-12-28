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

import io.github.loadup.commons.enums.ResultStatusEnum;
import io.github.loadup.commons.error.CommonException;
import io.github.loadup.commons.result.TechnicalResultCode;

/** Raised when an outbound HTTP call fails. */
public class HttpCallException extends CommonException {
    private final Kind kind;
    private final int statusCode;

    public HttpCallException(Kind kind) {
        this(kind, 0);
    }

    public HttpCallException(Kind kind, int statusCode) {
        super(kind);
        this.kind = kind;
        this.statusCode = statusCode;
    }

    public static HttpCallException forStatus(int statusCode) {
        if (statusCode == 401 || statusCode == 403) {
            return new HttpCallException(Kind.REMOTE_AUTH, statusCode);
        }
        if (statusCode >= 500) {
            return new HttpCallException(Kind.REMOTE_SYSTEM, statusCode);
        }
        if (statusCode == 413) {
            return new HttpCallException(Kind.SIZE_LIMIT, statusCode);
        }
        return new HttpCallException(Kind.RESPONSE_DECODING, statusCode);
    }

    public Kind getKind() {
        return kind;
    }

    public int getStatusCode() {
        return statusCode;
    }

    /** Failure kinds for outbound HTTP calls. */
    public enum Kind implements TechnicalResultCode {
        CONNECTION,
        TIMEOUT,
        TRANSPORT,
        SIZE_LIMIT,
        SERIALIZATION,
        RESPONSE_DECODING,
        REMOTE_AUTH,
        REMOTE_SYSTEM;

        public String getCode() {
            return "HTTP_" + name();
        }

        public String getStatus() {
            return ResultStatusEnum.FAIL.getCode();
        }

        public String getMessage() {
            return "HTTP call failed: " + name();
        }
    }
}
