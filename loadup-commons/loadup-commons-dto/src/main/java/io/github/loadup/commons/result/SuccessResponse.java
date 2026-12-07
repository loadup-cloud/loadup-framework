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

@Schema(description = "Successful response envelope")
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({"result", "data"})
@JsonIgnoreProperties({"traceId"})
/**
 * Successful response envelope.
 *
 * @param result result metadata
 * @param data business payload
 * @param <T> payload type
 */
public record SuccessResponse<T>(
        @Schema(description = "Result metadata") @JsonProperty("result")
        Result result,

        @Schema(description = "Business data") @JsonProperty("data") @JsonInclude(JsonInclude.Include.ALWAYS)
        T data)
        implements IResponse<T> {

    public static <T> SuccessResponse<T> of(T data) {
        return new SuccessResponse<>(Result.buildSuccess(), data);
    }

    public static SuccessResponse<Void> success() {
        return new SuccessResponse<>(Result.buildSuccess(), null);
    }

    @Override
    public Result getResult() {
        return result;
    }

    @Override
    public String toString() {
        return ToStringAsJson.reflectionToString(this);
    }
}
