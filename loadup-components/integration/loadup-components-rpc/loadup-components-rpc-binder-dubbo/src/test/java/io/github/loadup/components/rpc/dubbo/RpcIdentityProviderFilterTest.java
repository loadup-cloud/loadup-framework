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
package io.github.loadup.components.rpc.dubbo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.loadup.commons.enums.CommonResultCodeEnum;
import io.github.loadup.commons.error.CommonException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.apache.dubbo.rpc.Invocation;
import org.apache.dubbo.rpc.Invoker;
import org.apache.dubbo.rpc.Result;
import org.apache.dubbo.rpc.RpcContext;
import org.apache.dubbo.rpc.RpcException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

class RpcIdentityProviderFilterTest {
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private final RpcIdentityProviderFilter filter = new RpcIdentityProviderFilter();
    private final Invoker<?> invoker = mock(Invoker.class);
    private final Invocation invocation = mock(Invocation.class);

    private static String token(Instant expiresAt) {
        String header = encode("{\"alg\":\"RS256\"}");
        String claims = encode("{\"sub\":\"payment\",\"username\":\"service\",\"tenant_id\":\"tenant\","
                + "\"roles\":[\"SERVICE\"],\"permissions\":[\"pay:test\"],"
                + "\"exp\":"
                + expiresAt.getEpochSecond()
                + "}");
        return header + "." + claims + ".c2lnbmF0dXJl";
    }

    private static String encode(String value) {
        return ENCODER.encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void missingCredentialNeverReachesTheBusinessMethod() {
        when(invocation.getAttachment(RpcTokenContext.AUTHORIZATION)).thenReturn(null);

        var failure = assertThrows(RpcException.class, () -> filter.invoke(invoker, invocation));

        assertEquals(RpcException.AUTHORIZATION_EXCEPTION, failure.getCode());
        verifyNoInteractions(invoker);
    }

    @Test
    void expiredCredentialIsRejectedAsUnauthenticated() {
        when(invocation.getAttachment(RpcTokenContext.AUTHORIZATION))
                .thenReturn("Bearer " + token(Instant.now().minusSeconds(1)));

        var failure = assertThrows(RpcException.class, () -> filter.invoke(invoker, invocation));

        assertEquals(RpcException.AUTHORIZATION_EXCEPTION, failure.getCode());
        verifyNoInteractions(invoker);
    }

    @Test
    void bindsTheCallerIdentityAndRestoresThePreviousContext() {
        when(invocation.getAttachment(RpcTokenContext.AUTHORIZATION))
                .thenReturn("Bearer " + token(Instant.now().plusSeconds(300)));
        when(invocation.getArguments()).thenReturn(new Object[0]);
        when(invoker.invoke(invocation)).thenAnswer(call -> {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            assertNotNull(authentication);
            Jwt jwt = assertInstanceOf(Jwt.class, authentication.getCredentials());
            assertEquals("payment", jwt.getSubject());
            assertEquals("tenant", jwt.getClaimAsString("tenant_id"));
            assertTrue(authentication.getAuthorities().stream()
                    .anyMatch(authority -> "pay:test".equals(authority.getAuthority())));
            return mock(Result.class);
        });
        SecurityContext previous = SecurityContextHolder.createEmptyContext();
        SecurityContextHolder.setContext(previous);

        filter.invoke(invoker, invocation);

        assertSame(previous, SecurityContextHolder.getContext());
    }

    @Test
    void businessRejectionIsRewrittenWithItsDeclaredCode() {
        when(invocation.getAttachment(RpcTokenContext.AUTHORIZATION))
                .thenReturn("Bearer " + token(Instant.now().plusSeconds(300)));
        when(invocation.getArguments()).thenReturn(new Object[0]);
        when(invoker.invoke(invocation)).thenThrow(new CommonException(CommonResultCodeEnum.UNAUTHENTICATED));

        var failure = assertThrows(RpcException.class, () -> filter.invoke(invoker, invocation));

        assertEquals(RpcException.BIZ_EXCEPTION, failure.getCode());
        assertEquals(CommonResultCodeEnum.UNAUTHENTICATED.getCode(), RpcExceptionCodes.resultCode(failure));
    }

    @Test
    void invalidCommandIsRejectedBeforeTheBusinessMethod() {
        var validator = mock(Validator.class);
        var violation = mock(ConstraintViolation.class);
        when(validator.validate(any())).thenReturn(Set.of(violation));
        filter.setValidator(validator);
        when(invocation.getAttachment(RpcTokenContext.AUTHORIZATION))
                .thenReturn("Bearer " + token(Instant.now().plusSeconds(300)));
        when(invocation.getArguments()).thenReturn(new Object[] {"command"});

        var failure = assertThrows(RpcException.class, () -> filter.invoke(invoker, invocation));

        assertEquals(RpcException.VALIDATION_EXCEPTION, failure.getCode());
        verifyNoInteractions(invoker);
    }

    @Test
    void validatesTimestampShapesAndRejectsMalformedClaims() {
        for (String invalid :
                List.of("bad", "%.%.x", claims("{}"), claims("{\"exp\":\" \"}"), claims("{\"exp\":\"invalid\"}"))) {
            assertThrows(IllegalArgumentException.class, () -> RpcJwtClaims.parse(invalid));
        }
        var jwt = RpcJwtClaims.parse(claims("{\"iat\":\"1700000000\",\"exp\":\"4102444800\"}"));
        assertEquals(Instant.ofEpochSecond(1700000000), jwt.getIssuedAt());
    }

    private static String claims(String json) {
        return encode("{\"alg\":\"RS256\"}") + "." + encode(json) + ".c2ln";
    }

    @Test
    void clientClearsCredentialAfterFailureAndRejectsMissingValues() {
        var token = token(Instant.now().plusSeconds(60));
        assertThrows(IllegalArgumentException.class, () -> RpcTokenContext.call(null, () -> true));
        assertThrows(IllegalArgumentException.class, () -> RpcTokenContext.call("bad", () -> true));
        assertEquals(
                "Bearer " + token,
                RpcTokenContext.call(
                        token, () -> RpcContext.getClientAttachment().getAttachment(RpcTokenContext.AUTHORIZATION)));
        assertThrows(
                IllegalStateException.class,
                () -> RpcTokenContext.call(token, () -> {
                    throw new IllegalStateException();
                }));
        assertEquals(null, RpcContext.getClientAttachment().getAttachment(RpcTokenContext.AUTHORIZATION));
    }

    @Test
    void handlesResultExceptionsAndSkipsNullArguments() {
        when(invocation.getAttachment(RpcTokenContext.AUTHORIZATION))
                .thenReturn("Bearer " + token(Instant.now().plusSeconds(60)));
        when(invocation.getArguments()).thenReturn(new Object[] {null, "valid"});
        filter.setValidator(mock(Validator.class));
        var result = mock(Result.class);
        when(invoker.invoke(invocation)).thenReturn(result);
        when(result.hasException()).thenReturn(true);
        when(result.getException())
                .thenReturn(new CommonException(CommonResultCodeEnum.CONFLICT), new IllegalStateException());
        assertSame(result, filter.invoke(invoker, invocation));
        assertSame(result, filter.invoke(invoker, invocation));
        Mockito.verify(result).setException(any(RpcException.class));
    }

    @Test
    void rejectsOtherAuthorizationSchemes() {
        when(invocation.getAttachment(RpcTokenContext.AUTHORIZATION)).thenReturn("Basic ignored");
        assertThrows(RpcException.class, () -> filter.invoke(invoker, invocation));
        verifyNoInteractions(invoker);
    }
}
