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
package io.github.loadup.components.webmvc;

import io.github.loadup.commons.enums.ResultStatusEnum;
import io.github.loadup.commons.result.IResponse;
import io.github.loadup.components.observability.ApiResultMetrics;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/** Applies HTTP 200 and result metrics to explicit standard response envelopes. */
@RestControllerAdvice
public class ApiResponseAdvice implements ResponseBodyAdvice<Object> {
    private final ApiPathMatcher pathMatcher;
    private final ApiResultMetrics resultMetrics;

    public ApiResponseAdvice(ApiPathMatcher pathMatcher, ApiResultMetrics resultMetrics) {
        this.pathMatcher = pathMatcher;
        this.resultMetrics = resultMetrics;
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(
            Object body,
            MethodParameter returnType,
            MediaType selectedContentType,
            Class<? extends HttpMessageConverter<?>> selectedConverterType,
            ServerHttpRequest request,
            ServerHttpResponse response) {
        if (!(body instanceof IResponse<?> envelope)
                || !(request instanceof ServletServerHttpRequest servletRequest)
                || !pathMatcher.matches(
                        servletRequest.getServletRequest(),
                        servletRequest.getServletRequest().getRequestURI())) {
            return body;
        }
        // A transport size rejection must not be mistaken for a business response with HTTP 200.
        if (!(response instanceof ServletServerHttpResponse servletResponse)
                || servletResponse.getServletResponse().getStatus() != 413) {
            response.setStatusCode(HttpStatus.OK);
        }
        resultMetrics.record(envelope.getResult() != null
                && ResultStatusEnum.SUCCESS
                        .getCode()
                        .equals(envelope.getResult().getStatus()));
        return body;
    }
}
