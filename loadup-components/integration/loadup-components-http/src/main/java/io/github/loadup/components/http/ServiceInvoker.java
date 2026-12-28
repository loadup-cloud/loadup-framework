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
import io.github.loadup.commons.enums.ResultStatusEnum;
import io.github.loadup.commons.error.CommonException;
import io.github.loadup.commons.result.Result;
import io.github.loadup.commons.result.ResultCode;
import io.github.loadup.commons.result.ServiceResult;
import java.util.Objects;
import java.util.function.Supplier;

/** Unwraps internal service responses into payloads or typed local failures. */
public final class ServiceInvoker {
    private ServiceInvoker() {}

    public static <T> T invoke(Supplier<ServiceResult<T>> call, RemoteErrorMapper mapper, ResultCode fallback) {
        Objects.requireNonNull(call, "call");
        return unwrap(call.get(), mapper, fallback);
    }

    /** Translate remote refusals to local errors while preserving technical failures and causes. */
    public static <T> T invokeLocal(Supplier<ServiceResult<T>> call, RemoteErrorMapper mapper, ResultCode fallback) {
        try {
            return invoke(call, mapper, fallback);
        } catch (RemoteBusinessException failure) {
            throw new CommonException(failure.getResultCode(), failure);
        } catch (CommonException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new CommonException(fallback, failure);
        }
    }

    public static <T> T unwrap(ServiceResult<T> response, RemoteErrorMapper mapper, ResultCode fallback) {
        Objects.requireNonNull(mapper, "mapper");
        ResultCode.requireFailure(fallback);
        if (response == null || response.result() == null) {
            throw decodingFailure();
        }
        Result result = response.result();
        boolean successCode = CommonResultCodeEnum.SUCCESS.getCode().equals(result.getCode());
        boolean successStatus = ResultStatusEnum.SUCCESS.getCode().equals(result.getStatus());
        if (successCode && successStatus && response.data() != null) {
            return response.data();
        }
        if (!successCode
                && ResultStatusEnum.FAIL.getCode().equals(result.getStatus())
                && response.data() == null
                && RemoteResultCodes.isValidFailure(result.getCode())) {
            String remoteCode = result.getCode();
            ResultCode mapped = mapper.map(remoteCode);
            throw new RemoteBusinessException(remoteCode, mapped == null ? fallback : mapped);
        }
        throw decodingFailure();
    }

    private static HttpCallException decodingFailure() {
        return new HttpCallException(HttpCallException.Kind.RESPONSE_DECODING);
    }
}
