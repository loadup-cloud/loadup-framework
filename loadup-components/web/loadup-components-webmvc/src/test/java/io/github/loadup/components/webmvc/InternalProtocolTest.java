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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.github.loadup.commons.enums.CommonResultCodeEnum;
import io.github.loadup.commons.error.CommonException;
import io.github.loadup.commons.result.ServiceResult;
import io.github.loadup.commons.result.SuccessResponse;
import io.github.loadup.components.http.HttpCallException;
import io.github.loadup.components.observability.ApiResultMetrics;
import io.github.loadup.components.runtime.internalapi.InternalApiPathMatcher;
import jakarta.servlet.RequestDispatcher;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.error.ErrorAttributes;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;
import tools.jackson.databind.json.JsonMapper;

class InternalProtocolTest {
    private static StandaloneMockMvcBuilder mvc() {
        return mvc(new ApiPathMatcher());
    }

    private static StandaloneMockMvcBuilder mvc(ApiPathMatcher paths) {
        var json = JsonMapper.builder().build();
        return MockMvcBuilders.standaloneSetup(new Internal(), new Web(), new RecoveryInternal())
                .setControllerAdvice(
                        new ApiResponseAdvice(paths, mock(ApiResultMetrics.class)),
                        new ApiExceptionHandler(paths),
                        new InternalExceptionHandler(paths))
                .setMessageConverters(new StringHttpMessageConverter(), new JacksonJsonHttpMessageConverter(json));
    }

    @Test
    void dependencyFailuresRemainSystemFailuresAcrossServiceBoundaries() throws Exception {
        var mvc = mvc().build();
        for (var path : List.of("/api/internal/v1/timeout", "/api/internal/v1/wrapped-timeout")) {
            var response = mvc.perform(post(path)).andReturn().getResponse();
            assertThat(response.getStatus()).isEqualTo(500);
            assertThat(response.getContentAsString())
                    .contains("\"code\":\"SYS_ERROR\"", "\"data\":null")
                    .doesNotContain("HTTP_TIMEOUT", "CONFLICT");
            assertThat(HttpCallException.forStatus(response.getStatus()).getKind())
                    .isEqualTo(HttpCallException.Kind.REMOTE_SYSTEM);
        }
    }

    @Test
    void internalSuccessAndBusinessFailuresUseServiceResultWithProtocolStatus() throws Exception {
        var mvc = mvc().build();
        var success = mvc.perform(post("/api/internal/v1/value")).andReturn().getResponse();
        assertThat(success.getStatus()).isEqualTo(200);
        assertThat(success.getContentAsString()).contains("\"result\"", "\"code\":\"SUCCESS\"", "\"data\":\"value\"");
        for (var entry : Map.of("/api/internal/v1/business", "CONFLICT", "/api/internal/v1/invalid", "PARAM_ILLEGAL")
                .entrySet()) {
            var response = mvc.perform(post(entry.getKey())).andReturn().getResponse();
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getContentAsString())
                    .contains("\"result\"", "\"data\"", entry.getValue())
                    .doesNotContain("private-secret");
            assertThat(response.getContentAsString()).doesNotContain("traceId");
        }
        var system = mvc.perform(post("/api/internal/v1/system")).andReturn().getResponse();
        assertThat(system.getStatus()).isEqualTo(500);
        assertThat(system.getContentAsString()).contains("SYS_ERROR").doesNotContain("private-secret");
        var systemCode =
                mvc.perform(post("/api/internal/v1/system-code")).andReturn().getResponse();
        assertThat(systemCode.getStatus()).isEqualTo(500);
        assertThat(systemCode.getContentAsString()).contains("SYS_ERROR");
        var oversized =
                mvc.perform(post("/api/internal/v1/oversized")).andReturn().getResponse();
        assertThat(oversized.getStatus()).isEqualTo(413);
        assertThat(oversized.getContentAsString()).contains("PARAM_ILLEGAL");
        assertThatThrownBy(() -> mvc.perform(post("/api/internal/v1/denied")))
                .hasCauseInstanceOf(AccessDeniedException.class);
        var webSystem = mvc.perform(post("/api/web/system")).andReturn().getResponse();
        assertThat(webSystem.getStatus()).isEqualTo(200);
        assertThat(webSystem.getContentAsString()).contains("SYS_ERROR");
    }

    @Test
    void internalHandlerDecisionSurvivesErrorDispatch() throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/acquire/operations/recovery/tasks/detail");
        var paths = new ApiPathMatcher();
        var internal = new HandlerMethod(new Internal(), Internal.class.getDeclaredMethod("value"));
        var web = new HandlerMethod(new Web(), Web.class.getDeclaredMethod("value"));
        new ProtocolResponseInterceptor(paths).preHandle(request, new MockHttpServletResponse(), internal);
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, web);
        assertThat(paths.matches(request, request.getRequestURI())).isFalse();
        assertThat(paths.isInternal(request, request.getRequestURI())).isTrue();
        assertThat(paths.isInternal(
                        new MockHttpServletRequest("POST", "/api/internal/v1/value"), "/api/internal/v1/value"))
                .isTrue();
        assertThat(paths.matches(new MockHttpServletRequest("POST", "/api/web/value"), "/api/web/value"))
                .isTrue();
    }

    @Test
    void configuredInternalPrefixUsesInternalProtocolAndErrorDispatchWithoutWebWrapping() throws Exception {
        var paths = new ApiPathMatcher(new InternalApiPathMatcher(List.of("/api/payment/operations/recovery")));
        assertThat(paths.matches(
                        new MockHttpServletRequest("POST", "/api/payment/operations/recovery/value"),
                        "/api/payment/operations/recovery/value"))
                .isFalse();
        assertThat(paths.matches(new MockHttpServletRequest("POST", "/api/web/value"), "/api/web/value"))
                .isTrue();
        assertThat(paths.matches(
                        new MockHttpServletRequest("POST", "/api/payment/operations/recovery-extra/value"),
                        "/api/payment/operations/recovery-extra/value"))
                .isTrue();

        var mvc = mvc(paths).build();
        var success = mvc.perform(post("/api/payment/operations/recovery/value"))
                .andReturn()
                .getResponse();
        assertThat(success.getStatus()).isEqualTo(200);
        assertThat(success.getContentAsString())
                .contains("\"result\"", "\"code\":\"SUCCESS\"", "\"data\":\"value\"")
                .doesNotContain("\"data\":{\"result\"");
        var business = mvc.perform(post("/api/payment/operations/recovery/business"))
                .andReturn()
                .getResponse();
        assertThat(business.getStatus()).isEqualTo(200);
        assertThat(business.getContentAsString()).contains("\"result\"", "CONFLICT", "\"data\"");
        var system = mvc.perform(post("/api/payment/operations/recovery/system"))
                .andReturn()
                .getResponse();
        assertThat(system.getStatus()).isEqualTo(500);
        assertThat(system.getContentAsString()).contains("SYS_ERROR").doesNotContain("private-secret");

        var attributes = mock(ErrorAttributes.class);
        when(attributes.getError(any())).thenReturn(new IllegalStateException("private-secret"));
        when(attributes.getErrorAttributes(any(), any())).thenReturn(Map.of("error", "protocol-error"));
        var errors = MockMvcBuilders.standaloneSetup(new ApiErrorController(paths, attributes))
                .addPlaceholderValue("spring.web.error.path", "/error")
                .setMessageConverters(
                        new JacksonJsonHttpMessageConverter(JsonMapper.builder().build()))
                .build();
        var internalAuthFailure = errors.perform(post("/error")
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 401)
                        .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/payment/operations/recovery/missing"))
                .andReturn()
                .getResponse();
        assertThat(internalAuthFailure.getStatus()).isEqualTo(401);
        assertThat(internalAuthFailure.getContentAsString())
                .contains("\"result\"", "UNAUTHENTICATED")
                .doesNotContain("private-secret");
        var webAuthFailure = errors.perform(post("/error")
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 401)
                        .requestAttr(
                                RequestDispatcher.ERROR_REQUEST_URI, "/api/payment/operations/recovery-extra/missing"))
                .andReturn()
                .getResponse();
        assertThat(webAuthFailure.getStatus()).isEqualTo(200);
        assertThat(webAuthFailure.getContentAsString()).contains("UNAUTHENTICATED");
    }

    @Test
    void internalErrorDispatchPreservesAuthAndServerStatuses() throws Exception {
        var attributes = mock(ErrorAttributes.class);
        when(attributes.getError(any())).thenReturn(new IllegalStateException("private-secret"));
        when(attributes.getErrorAttributes(any(), any())).thenReturn(Map.of("error", "protocol-error"));
        var mvc = MockMvcBuilders.standaloneSetup(new ApiErrorController(new ApiPathMatcher(), attributes))
                .addPlaceholderValue("spring.web.error.path", "/error")
                .setMessageConverters(
                        new JacksonJsonHttpMessageConverter(JsonMapper.builder().build()))
                .build();
        for (var entry : Map.of(
                        400, 200,
                        404, 200,
                        405, 200,
                        415, 200,
                        401, 401,
                        403, 403,
                        413, 413,
                        500, 500,
                        503, 503)
                .entrySet()) {
            var response = mvc.perform(post("/error")
                            .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, entry.getKey())
                            .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/internal/v1/missing"))
                    .andReturn()
                    .getResponse();
            assertThat(response.getStatus()).isEqualTo(entry.getValue());
            assertThat(response.getContentAsString())
                    .contains("\"result\"", "\"data\"")
                    .doesNotContain("private-secret", "traceId");
        }
        assertThat(mvc.perform(post("/error")
                                .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 401)
                                .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/internal/v1/missing"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .contains("UNAUTHENTICATED");
        assertThat(mvc.perform(post("/error")
                                .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 403)
                                .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/internal/v1/missing"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .contains("ACCESS_DENIED");
        var protocol = mvc.perform(post("/error")
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 404)
                        .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/internal/v1/protocol")
                        .requestAttr(ProtocolResponse.class.getName(), Boolean.TRUE))
                .andReturn()
                .getResponse();
        assertThat(protocol.getStatus()).isEqualTo(404);
        assertThat(protocol.getContentAsString()).contains("protocol-error").doesNotContain("\"result\"");
    }

    @RestController
    @InternalApi
    static class Internal {
        @PostMapping("/api/internal/v1/value")
        ServiceResult<String> value() {
            return ServiceResult.success("value");
        }

        @PostMapping("/api/internal/v1/business")
        Object business() {
            throw new CommonException(CommonResultCodeEnum.CONFLICT, new IllegalStateException("private-secret"));
        }

        @PostMapping("/api/internal/v1/timeout")
        Object timeout() {
            throw new HttpCallException(HttpCallException.Kind.TIMEOUT);
        }

        @PostMapping("/api/internal/v1/wrapped-timeout")
        Object wrappedTimeout() {
            throw new CommonException(
                    CommonResultCodeEnum.CONFLICT, new HttpCallException(HttpCallException.Kind.TIMEOUT));
        }

        @PostMapping("/api/internal/v1/system")
        Object system() {
            throw new IllegalStateException("private-secret");
        }

        @PostMapping("/api/internal/v1/system-code")
        Object systemCode() {
            throw new CommonException(CommonResultCodeEnum.SYS_ERROR);
        }

        @PostMapping("/api/internal/v1/invalid")
        Object invalid() {
            throw new IllegalArgumentException("private-secret");
        }

        @PostMapping("/api/internal/v1/oversized")
        Object oversized() {
            throw new RequestBodyLimitException();
        }

        @PostMapping("/api/internal/v1/denied")
        Object denied() {
            throw new AccessDeniedException("denied");
        }
    }

    @RestController
    @InternalApi
    @RequestMapping("/api/payment/operations/recovery")
    static class RecoveryInternal {
        @PostMapping("/value")
        ServiceResult<String> value() {
            return ServiceResult.success("value");
        }

        @PostMapping("/business")
        Object business() {
            throw new CommonException(CommonResultCodeEnum.CONFLICT, new IllegalStateException("private-secret"));
        }

        @PostMapping("/system")
        Object system() {
            throw new IllegalStateException("private-secret");
        }
    }

    @RestController
    static class Web {
        @PostMapping("/api/web/value")
        SuccessResponse<String> value() {
            return SuccessResponse.of("value");
        }

        @PostMapping("/api/web/system")
        Object system() {
            throw new IllegalStateException("private-secret");
        }
    }
}
