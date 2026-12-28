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

import io.github.loadup.commons.enums.CommonResultCodeEnum;
import io.github.loadup.commons.error.CommonException;
import io.github.loadup.commons.log.LogUtil;
import io.github.loadup.commons.result.FailureResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/** Maps exceptions to standard failure responses. */
@RestControllerAdvice
public final class ApiExceptionHandler {
    private final ApiPathMatcher paths;

    public ApiExceptionHandler(ApiPathMatcher paths) {
        this.paths = paths;
    }

    @ExceptionHandler(RequestBodyLimitException.class)
    public ResponseEntity<FailureResponse<Void>> oversizedBody() {
        return ResponseEntity.status(413).body(FailureResponse.of(CommonResultCodeEnum.PARAM_ILLEGAL));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<FailureResponse<Void>> oversizedMultipart(
            MaxUploadSizeExceededException failure, HttpServletRequest request) throws Exception {
        requireApi(request, failure);
        return oversizedBody();
    }

    @ExceptionHandler(CommonException.class)
    public FailureResponse<Void> business(CommonException failure, HttpServletRequest request) throws Exception {
        requireApi(request, failure);
        return businessResponse(failure);
    }

    @ExceptionHandler({
        MethodArgumentNotValidException.class,
        ConstraintViolationException.class,
        HandlerMethodValidationException.class,
        HttpMessageNotReadableException.class,
        IllegalArgumentException.class
    })
    public FailureResponse<Void> invalid(Exception failure, HttpServletRequest request) throws Exception {
        requireApi(request, failure);
        CommonException business = ExceptionHandlerSupport.findCommonException(failure);
        return business == null ? FailureResponse.of(CommonResultCodeEnum.PARAM_ILLEGAL) : businessResponse(business);
    }

    @ExceptionHandler(Exception.class)
    public FailureResponse<Void> system(Exception failure, HttpServletRequest request) throws Exception {
        requireApi(request, failure);
        if (ExceptionHandlerSupport.isSecurityFailure(failure)) {
            throw failure;
        }
        LogUtil.error(
                ApiExceptionHandler.class,
                "API request failed; failureType={}",
                failure.getClass().getName());
        return FailureResponse.of(CommonResultCodeEnum.SYS_ERROR);
    }

    private FailureResponse<Void> businessResponse(CommonException failure) {
        ExceptionHandlerSupport.logCodedFailure(
                ApiExceptionHandler.class, "Coded API failure; code={}; causeType={}", failure);
        return FailureResponse.of(failure.getResultCode());
    }

    private void requireApi(HttpServletRequest request, Exception failure) throws Exception {
        if (!paths.matches(request, request.getRequestURI())) {
            throw failure;
        }
    }
}
