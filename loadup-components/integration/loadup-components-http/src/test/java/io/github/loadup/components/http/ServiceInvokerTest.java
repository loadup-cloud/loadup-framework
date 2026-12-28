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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.loadup.commons.enums.CommonResultCodeEnum;
import io.github.loadup.commons.error.CommonException;
import io.github.loadup.commons.result.Result;
import io.github.loadup.commons.result.ResultCode;
import io.github.loadup.commons.result.ServiceResult;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ServiceInvokerTest {
    private static final RemoteErrorMapper MAPPER =
            RemoteErrorMapper.of(Map.of("PAYMENT_EXPIRED", CommonResultCodeEnum.CONFLICT));

    @Test
    void localInvocationPreservesTechnicalFailuresAndTranslatesOnlyRemoteRejections() {
        var fallback = CommonResultCodeEnum.PROCESS_FAIL;
        var timeout = new HttpCallException(HttpCallException.Kind.TIMEOUT);
        assertThatThrownBy(() -> ServiceInvoker.invokeLocal(
                        () -> {
                            throw timeout;
                        },
                        MAPPER,
                        fallback))
                .isSameAs(timeout);
        assertThatThrownBy(() -> ServiceInvoker.invokeLocal(() -> remoteFailure("PAYMENT_EXPIRED"), MAPPER, fallback))
                .isExactlyInstanceOf(CommonException.class)
                .hasCauseInstanceOf(RemoteBusinessException.class)
                .isInstanceOfSatisfying(
                        CommonException.class,
                        error -> assertThat(error.getResultCode()).isEqualTo(CommonResultCodeEnum.CONFLICT));
        var unexpected = new IllegalStateException();
        assertThatThrownBy(() -> ServiceInvoker.invokeLocal(
                        () -> {
                            throw unexpected;
                        },
                        MAPPER,
                        fallback))
                .hasCause(unexpected)
                .isInstanceOfSatisfying(
                        CommonException.class,
                        error -> assertThat(error.getResultCode()).isEqualTo(fallback));
    }

    @Test
    void returnsPayloadForSuccessfulServiceResult() {
        assertThat(ServiceInvoker.unwrap(
                        ServiceResult.success("value"), RemoteErrorMapper.none(), CommonResultCodeEnum.PROCESS_FAIL))
                .isEqualTo("value");
        assertThat(ServiceInvoker.invoke(
                        () -> ServiceResult.success("called"),
                        RemoteErrorMapper.none(),
                        CommonResultCodeEnum.PROCESS_FAIL))
                .isEqualTo("called");
    }

    @Test
    void mapsWhitelistedRemoteCodeAndFallsBackForUnknownCode() {
        assertThatThrownBy(() -> ServiceInvoker.unwrap(
                        remoteFailure("PAYMENT_EXPIRED"), MAPPER, CommonResultCodeEnum.PROCESS_FAIL))
                .isInstanceOfSatisfying(RemoteBusinessException.class, failure -> {
                    assertThat(failure.getRemoteCode()).isEqualTo("PAYMENT_EXPIRED");
                    assertThat(failure.getResultCode()).isEqualTo(CommonResultCodeEnum.CONFLICT);
                    assertThat(failure).hasNoCause();
                });
        assertThatThrownBy(() ->
                        ServiceInvoker.unwrap(remoteFailure("UNLISTED"), MAPPER, CommonResultCodeEnum.PROCESS_FAIL))
                .isInstanceOfSatisfying(RemoteBusinessException.class, failure -> {
                    assertThat(failure.getRemoteCode()).isEqualTo("UNLISTED");
                    assertThat(failure.getResultCode()).isEqualTo(CommonResultCodeEnum.PROCESS_FAIL);
                });
    }

    @Test
    void rejectsMalformedSuccessAndFailureEnvelopes() {
        ServiceResult<?>[] invalid = {
            null,
            new ServiceResult<>(Result.buildSuccess(), null),
            new ServiceResult<>(Result.buildFailure(CommonResultCodeEnum.CONFLICT), "unexpected"),
            new ServiceResult<>(result("NOT_FOUND", "U"), null),
            new ServiceResult<>(result("unsafe-code", "F"), null)
        };
        for (var response : invalid) {
            assertThatThrownBy(() -> ServiceInvoker.unwrap(response, MAPPER, CommonResultCodeEnum.PROCESS_FAIL))
                    .isInstanceOfSatisfying(
                            HttpCallException.class,
                            failure ->
                                    assertThat(failure.getKind()).isEqualTo(HttpCallException.Kind.RESPONSE_DECODING));
        }
    }

    @Test
    void acceptsOnlyWellFormedNonSuccessRemoteCodes() {
        String maxLength = "A" + "1".repeat(63);
        assertThat(RemoteResultCodes.isValidFailure("PAYMENT_EXPIRED")).isTrue();
        assertThat(RemoteResultCodes.isValidFailure(maxLength)).isTrue();

        for (String invalid : new String[] {null, "", "SUCCESS", "unsafe-code", "1CODE", "A".repeat(65)}) {
            assertThat(RemoteResultCodes.isValidFailure(invalid)).isFalse();
            assertThatThrownBy(() -> new RemoteBusinessException(invalid, CommonResultCodeEnum.CONFLICT))
                    .isInstanceOf(IllegalArgumentException.class);
            var mappings = new HashMap<String, ResultCode>();
            mappings.put(invalid, CommonResultCodeEnum.CONFLICT);
            assertThatThrownBy(() -> RemoteErrorMapper.of(mappings)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void classifiesHttpStatusFailuresWithoutRetryingOrLeakingRemoteDetails() {
        assertThat(HttpCallException.forStatus(401).getKind()).isEqualTo(HttpCallException.Kind.REMOTE_AUTH);
        assertThat(HttpCallException.forStatus(403).getKind()).isEqualTo(HttpCallException.Kind.REMOTE_AUTH);
        assertThat(HttpCallException.forStatus(503).getKind()).isEqualTo(HttpCallException.Kind.REMOTE_SYSTEM);
        assertThat(HttpCallException.forStatus(413).getKind()).isEqualTo(HttpCallException.Kind.SIZE_LIMIT);
        assertThat(HttpCallException.forStatus(405).getKind()).isEqualTo(HttpCallException.Kind.RESPONSE_DECODING);
        assertThat(HttpCallException.forStatus(503).getStatusCode()).isEqualTo(503);
    }

    private static <T> ServiceResult<T> remoteFailure(String code) {
        return new ServiceResult<>(result(code, "F"), null);
    }

    private static Result result(String code, String status) {
        try {
            var ctor = Result.class.getDeclaredConstructor(String.class, String.class, String.class);
            ctor.setAccessible(true);
            return ctor.newInstance(code, status, "remote sensitive detail");
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
}
