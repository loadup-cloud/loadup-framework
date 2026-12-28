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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import io.github.loadup.commons.json.ToStringAsJson;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Objects;

@Schema(description = "Internal service response envelope")
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"result", "data"})
@JsonIgnoreProperties({"traceId"})
/**
 * Internal service HTTP envelope. Web controllers keep using {@link SuccessResponse} and {@link
 * FailureResponse}; business interfaces return payloads directly.
 *
 * @param result result metadata
 * @param data business payload
 * @param <T> payload type
 */
public record ServiceResult<T>(
        @Schema(description = "Result metadata") @JsonProperty("result")
        Result result,

        @Schema(description = "Business data") @JsonProperty("data") @JsonInclude(JsonInclude.Include.ALWAYS)
        T data) {

    public ServiceResult {
        Objects.requireNonNull(result, "result");
    }

    public static <T> ServiceResult<T> success(T data) {
        return new ServiceResult<>(Result.buildSuccess(), Objects.requireNonNull(data, "data"));
    }

    public static <T> ServiceResult<T> failure(ResultCode code) {
        return new ServiceResult<>(Result.buildFailure(code), null);
    }

    @Override
    public String toString() {
        return ToStringAsJson.reflectionToString(this);
    }
}
