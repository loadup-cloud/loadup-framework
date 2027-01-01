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
package io.github.loadup.components.resourceserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import io.github.loadup.commons.enums.CommonResultCodeEnum;
import io.github.loadup.components.authserver.properties.LoadUpAuthServerProperties;
import io.github.loadup.components.observability.ApiResultMetrics;
import io.github.loadup.components.resourceserver.autoconfigure.ResourceServerAutoConfiguration;
import io.github.loadup.components.runtime.autoconfigure.InternalApiAutoConfiguration;
import io.github.loadup.components.runtime.json.autoconfigure.JsonAutoConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletResponse;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.json.JsonMapper;

class ResourceServerSecurityTest {
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    JsonAutoConfiguration.class,
                    JacksonAutoConfiguration.class,
                    InternalApiAutoConfiguration.class,
                    ResourceServerAutoConfiguration.class))
            .withUserConfiguration(SecuritySupport.class)
            .withPropertyValues(
                    "loadup.security.resource-server.enabled=true",
                    "loadup.security.resource-server.issuer-uri=https://issuer.test",
                    "loadup.security.resource-server.audience=merchant-api");

    private static MockHttpServletResponse request(Filter filter, String path, String token, Runnable endpoint)
            throws Exception {
        var request = new MockHttpServletRequest("POST", path);
        request.setServletPath(path);
        if (token != null) {
            request.addHeader("Authorization", "Bearer " + token);
        }
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (incoming, outgoing) -> {
            endpoint.run();
            ((HttpServletResponse) outgoing).setStatus(200);
        });
        assertThat(request.getSession(false)).isNull();
        return response;
    }

    private static void assertFailure(MockHttpServletResponse response, CommonResultCodeEnum code) throws Exception {
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).startsWith("application/json");
        var json = JsonMapper.builder().build().readTree(response.getContentAsString());
        assertThat(json.path("result").path("code").asString()).isEqualTo(code.getCode());
        assertThat(json.has("data")).isTrue();
        assertThat(response.getContentAsString()).doesNotContain("sensitive decoder detail");
    }

    private static void assertInternalFailure(MockHttpServletResponse response, CommonResultCodeEnum code)
            throws Exception {
        assertThat(response.getStatus()).isEqualTo(code == CommonResultCodeEnum.UNAUTHENTICATED ? 401 : 403);
        assertThat(response.getContentType()).startsWith("application/json");
        var json = JsonMapper.builder().build().readTree(response.getContentAsString());
        assertThat(json.path("result").path("code").asString()).isEqualTo(code.getCode());
        assertThat(json.path("data").isNull()).isTrue();
        assertThat(response.getContentAsString()).doesNotContain("sensitive decoder detail");
    }

    @Test
    void unauthenticatedApiRequestReturnsJsonBusinessFailureAndRecordsOutcome() {
        runner.run(application -> {
            var response = request(
                    application.getBean("springSecurityFilterChain", Filter.class), "/api/private", null, () -> {});
            assertFailure(response, CommonResultCodeEnum.UNAUTHENTICATED);
            assertThat(application
                            .getBean(SimpleMeterRegistry.class)
                            .get("loadup.api.responses")
                            .tag("outcome", "failure")
                            .counter()
                            .count())
                    .isEqualTo(1);
            assertThat(response.getHeader("WWW-Authenticate")).isNull();
        });
    }

    @Test
    void bearerAuthenticationUsesVerifiedPrincipalAndDoesNotCreateSession() {
        runner.run(application -> {
            var called = new AtomicBoolean();
            Filter filter = application.getBean("springSecurityFilterChain", Filter.class);
            var response = request(filter, "/api/private", "valid", () -> {
                var authentication = SecurityContextHolder.getContext().getAuthentication();
                assertThat(authentication.getName()).isEqualTo("merchant-user");
                assertThat(authentication.isAuthenticated()).isTrue();
                called.set(true);
            });
            assertThat(called).isTrue();
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        });
    }

    @Test
    void invalidBearerAndWrongAudienceReturnSafeUnauthenticatedEnvelopes() {
        runner.run(application -> {
            Filter filter = application.getBean("springSecurityFilterChain", Filter.class);
            assertFailure(request(filter, "/api/private", "invalid", () -> {}), CommonResultCodeEnum.UNAUTHENTICATED);
            assertFailure(
                    request(filter, "/api/private", "wrong-audience", () -> {}), CommonResultCodeEnum.UNAUTHENTICATED);
        });
    }

    @Test
    void internalApiAuthenticationFailuresPreserveStatusAndUseServiceResult() {
        runner.run(application -> {
            var filter = application.getBean("springSecurityFilterChain", Filter.class);
            assertInternalFailure(
                    request(filter, "/api/internal/v1/payment/operations", null, () -> {}),
                    CommonResultCodeEnum.UNAUTHENTICATED);
            assertInternalFailure(
                    request(filter, "/api/internal/v1/payment/operations", "valid", () -> {
                        try {
                            application.getBean(ProtectedService.class).adminOnly();
                        } catch (Exception failure) {
                            throw new RuntimeException(failure);
                        }
                    }),
                    CommonResultCodeEnum.ACCESS_DENIED);
        });
    }

    @Test
    void configuredInternalPathPrefixesUseInternalAuthFailureContract() {
        runner.withPropertyValues("loadup.internal-api.path-prefixes[0]=/api/payment/operations/recovery/")
                .run(application -> {
                    var filter = application.getBean("springSecurityFilterChain", Filter.class);
                    assertInternalFailure(
                            request(filter, "/api/payment/operations/recovery/tasks", null, () -> {}),
                            CommonResultCodeEnum.UNAUTHENTICATED);
                    assertInternalFailure(
                            request(filter, "/api/payment/operations/recovery/tasks", "valid", () -> {
                                try {
                                    application.getBean(ProtectedService.class).adminOnly();
                                } catch (Exception failure) {
                                    throw new RuntimeException(failure);
                                }
                            }),
                            CommonResultCodeEnum.ACCESS_DENIED);
                    assertFailure(
                            request(filter, "/api/payment/operations/recovery-extra/tasks", null, () -> {}),
                            CommonResultCodeEnum.UNAUTHENTICATED);
                });
    }

    @Test
    void permissionFailureReturnsAccessDeniedEnvelopeAfterAuthentication() {
        runner.run(application -> {
            var protectedService = application.getBean(ProtectedService.class);
            var response = request(
                    application.getBean("springSecurityFilterChain", Filter.class),
                    "/api/private",
                    "valid",
                    protectedService::adminOnly);
            assertFailure(response, CommonResultCodeEnum.ACCESS_DENIED);
        });
    }

    @Test
    void configuredPublicPathsAndNonApiProtocolsPassThrough() {
        runner.withPropertyValues("loadup.security.resource-server.permit-all[0]=/api/public")
                .run(application -> {
                    Filter filter = application.getBean("springSecurityFilterChain", Filter.class);
                    var calls = new AtomicInteger();
                    assertThat(request(filter, "/api/public", null, calls::incrementAndGet)
                                    .getStatus())
                            .isEqualTo(200);
                    assertThat(request(filter, "/actuator/health", null, calls::incrementAndGet)
                                    .getStatus())
                            .isEqualTo(200);
                    assertThat(calls).hasValue(2);
                    assertFailure(
                            request(filter, "/api/private", null, calls::incrementAndGet),
                            CommonResultCodeEnum.UNAUTHENTICATED);
                    assertThat(calls).hasValue(2);
                });
    }

    @Test
    void defaultChainCanBeDisabledWhileConverterRemainsAvailable() {
        runner.withPropertyValues("loadup.security.resource-server.default-security-filter-chain=false")
                .run(application -> {
                    assertThat(application).hasNotFailed().doesNotHaveBean(SecurityFilterChain.class);
                    assertThat(application).hasSingleBean(LoadUpJwtAuthenticationConverter.class);
                    assertThat(application
                                    .getBean(ResourceServerProperties.class)
                                    .isDefaultSecurityFilterChain())
                            .isFalse();
                });
    }

    @Test
    void disabledResourceServerDoesNotContributeItsChain() {
        runner.withPropertyValues("loadup.security.resource-server.enabled=false")
                .run(application ->
                        assertThat(application).hasNotFailed().doesNotHaveBean(ResourceServerAutoConfiguration.class));
    }

    @Test
    void missingIssuerOrAudienceFailsStartupEvenWithCustomDecoder() {
        runner.withPropertyValues("loadup.security.resource-server.audience=")
                .run(application -> assertThat(application).hasFailed());
        runner.withPropertyValues("loadup.security.resource-server.issuer-uri=")
                .run(application -> assertThat(application).hasFailed());
    }

    @Test
    void decoderFactoryValidatesSettingsAndBuildsLazyJwkDecoder() {
        var configuration = new ResourceServerAutoConfiguration();
        var properties = new ResourceServerProperties();
        assertThatThrownBy(() -> configuration.resourceServerJwtDecoder(properties, new DefaultResourceLoader()))
                .isInstanceOf(IllegalArgumentException.class);
        properties.setIssuerUri("https://issuer.test");
        assertThatThrownBy(() -> configuration.resourceServerJwtDecoder(properties, new DefaultResourceLoader()))
                .isInstanceOf(IllegalArgumentException.class);
        properties.setAudience("merchant-api");
        properties.setJwkSetUri("https://issuer.test/jwks");
        assertThat(configuration.resourceServerJwtDecoder(properties, new DefaultResourceLoader()))
                .isNotNull();
    }

    @Test
    void configuredDecoderRequiresIssuerAndAudienceBeforeSelectingAKeySource() {
        var configuration = new ResourceServerAutoConfiguration();
        var properties = new ResourceServerProperties();
        var loader = new DefaultResourceLoader();
        ObjectProvider<JWKSource<SecurityContext>> keys = provider(null);
        ObjectProvider<LoadUpAuthServerProperties> issuer = provider(null);
        assertThatThrownBy(() -> configuration.configuredResourceServerJwtDecoder(properties, loader, keys, issuer))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Resource server requires issuer-uri and audience");
        properties.setIssuerUri("https://issuer.test");
        assertThatThrownBy(() -> configuration.configuredResourceServerJwtDecoder(properties, loader, keys, issuer))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Resource server requires issuer-uri and audience");
    }

    @Test
    void matchingIssuerUsesLocalKeysAndExplicitKeySourcesTakePrecedence() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        var key = new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                .privateKey(pair.getPrivate())
                .build();
        var properties = new ResourceServerProperties();
        properties.setIssuerUri("https://issuer.test");
        properties.setAudience("merchant-api");
        var signing = new LoadUpAuthServerProperties();
        signing.setIssuer(properties.getIssuerUri());
        ObjectProvider<JWKSource<SecurityContext>> keys = provider(new ImmutableJWKSet<>(new JWKSet(key)));
        var signingProperties = provider(signing);
        var configuration = new ResourceServerAutoConfiguration();
        var loader = new DefaultResourceLoader();
        var decoder = configuration.configuredResourceServerJwtDecoder(properties, loader, keys, signingProperties);
        var valid = new JWTClaimsSet.Builder()
                .issuer(signing.getIssuer())
                .audience("merchant-api")
                .subject("local-client")
                .claim("token_use", "access")
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .build();
        assertThat(decoder.decode(sign(valid, key)).getSubject()).isEqualTo("local-client");
        var wrongAudience =
                new JWTClaimsSet.Builder(valid).audience("other-api").build();
        String wrongAudienceToken = sign(wrongAudience, key);
        assertThatThrownBy(() -> decoder.decode(wrongAudienceToken)).isInstanceOf(JwtValidationException.class);

        properties.setJwkSetUri("https://external.test/jwks");
        assertThat(configuration.configuredResourceServerJwtDecoder(properties, loader, keys, signingProperties))
                .isInstanceOf(NimbusJwtDecoder.class);
        signing.setIssuer("https://other-issuer.test");
        assertThat(configuration.configuredResourceServerJwtDecoder(properties, loader, keys, signingProperties))
                .isInstanceOf(NimbusJwtDecoder.class);
        assertThat(configuration.configuredResourceServerJwtDecoder(properties, loader, keys, provider(null)))
                .isInstanceOf(NimbusJwtDecoder.class);
        signing.setIssuer(properties.getIssuerUri());
        properties.setPublicKeyLocation("classpath:unneeded-public-key.pem");
        assertThatThrownBy(() ->
                        configuration.configuredResourceServerJwtDecoder(properties, loader, keys, signingProperties))
                .hasMessage("Configure public-key-location or jwk-set-uri, not both");
    }

    private static String sign(JWTClaimsSet claims, RSAKey key) throws Exception {
        var token = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        token.sign(new RSASSASigner(key));
        return token.serialize();
    }

    private static <T> ObjectProvider<T> provider(T bean) {
        return new ObjectProvider<>() {
            @Override
            public T getIfAvailable() {
                return bean;
            }
        };
    }

    @Test
    void verifiesOfflinePublicKeyAndPreservesIssuerAudienceAndExpiryValidation() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        String pem = "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'})
                        .encodeToString(pair.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n";
        var loader = new DefaultResourceLoader();
        loader.addProtocolResolver((location, ignored) -> {
            assertThat(location).isEqualTo("classpath:test-public.pem");
            return new ByteArrayResource(pem.getBytes(StandardCharsets.US_ASCII));
        });
        var properties = new ResourceServerProperties();
        properties.setIssuerUri("https://offline-issuer.invalid");
        properties.setAudience("merchant-api");
        properties.setPublicKeyLocation("classpath:test-public.pem");
        var configuration = new ResourceServerAutoConfiguration();
        var decoder = configuration.resourceServerJwtDecoder(properties, loader);
        var valid = new JWTClaimsSet.Builder()
                .issuer(properties.getIssuerUri())
                .audience("merchant-api")
                .subject("payment")
                .claim("token_use", "access")
                .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                .build();
        for (var claims : List.of(
                valid,
                new JWTClaimsSet.Builder(valid).issuer("https://other.invalid").build(),
                new JWTClaimsSet.Builder(valid).audience("other-api").build(),
                new JWTClaimsSet.Builder(valid)
                        .expirationTime(Date.from(Instant.now().minusSeconds(300)))
                        .build(),
                new JWTClaimsSet.Builder(valid).claim("token_use", "refresh").build())) {
            var token = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
            token.sign(new RSASSASigner(pair.getPrivate()));
            if (claims == valid) {
                assertThat(decoder.decode(token.serialize()).getSubject()).isEqualTo("payment");
            } else {
                assertThatThrownBy(() -> decoder.decode(token.serialize())).isInstanceOf(JwtException.class);
            }
        }
        var invalidSignature = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), valid);
        invalidSignature.sign(new RSASSASigner(generator.generateKeyPair().getPrivate()));
        assertThatThrownBy(() -> decoder.decode(invalidSignature.serialize())).isInstanceOf(BadJwtException.class);
        properties.setJwkSetUri("https://other.invalid/jwks");
        assertThatThrownBy(() -> configuration.resourceServerJwtDecoder(properties, loader))
                .isInstanceOf(IllegalArgumentException.class);
        properties.setJwkSetUri(null);
        properties.setPublicKeyLocation("file:/missing-offline-key.pem");
        assertThatThrownBy(() -> configuration.resourceServerJwtDecoder(properties, new DefaultResourceLoader()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void discoversIssuerMetadataAndVerifiesSignatureUsingLocalJwks() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var keyPair = generator.generateKeyPair();
        RSAKey key = new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
                .privateKey(keyPair.getPrivate())
                .keyID("test-rsa")
                .algorithm(JWSAlgorithm.RS256)
                .build();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String issuer = "http://127.0.0.1:" + server.getAddress().getPort();
        AtomicInteger metadataRequests = new AtomicInteger();
        AtomicInteger jwksRequests = new AtomicInteger();
        server.createContext("/.well-known/openid-configuration", exchange -> {
            metadataRequests.incrementAndGet();
            byte[] body = ("{\"issuer\":\""
                            + issuer
                            + "\",\"jwks_uri\":\""
                            + issuer
                            + "/jwks\",\"id_token_signing_alg_values_supported\":[\"RS256\"]}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var response = exchange.getResponseBody()) {
                response.write(body);
            }
            exchange.close();
        });
        server.createContext("/jwks", exchange -> {
            jwksRequests.incrementAndGet();
            byte[] body = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var response = exchange.getResponseBody()) {
                response.write(body);
            }
            exchange.close();
        });
        server.start();
        try {
            var properties = new ResourceServerProperties();
            properties.setIssuerUri(issuer);
            properties.setAudience("merchant-api");
            var decoder = new ResourceServerAutoConfiguration()
                    .resourceServerJwtDecoder(properties, new DefaultResourceLoader());
            var claims = new JWTClaimsSet.Builder()
                    .issuer(issuer)
                    .audience("merchant-api")
                    .subject("merchant-user")
                    .issueTime(Date.from(Instant.now().minusSeconds(5)))
                    .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                    .claim("token_use", "access")
                    .build();
            var token = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test-rsa").build(), claims);
            token.sign(new RSASSASigner(key));
            Jwt verified = decoder.decode(token.serialize());
            assertThat(verified.getSubject()).isEqualTo("merchant-user");
            assertThat(verified.getIssuer().toString()).isEqualTo(issuer);
            assertThat(verified.getAudience()).containsExactly("merchant-api");
            assertThat(metadataRequests.get()).isPositive();
            assertThat(jwksRequests.get()).isPositive();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void nullPublicPathsDoNotDisableAuthenticationForApiRequests() {
        ResourceServerProperties properties = new ResourceServerProperties();
        properties.setPermitAll(null);
        String beanName = "loadup.security.resource-server-" + ResourceServerProperties.class.getName();
        runner.withBean(beanName, ResourceServerProperties.class, () -> properties)
                .run(application -> {
                    assertThat(application).hasNotFailed();
                    assertThat(application
                                    .getBean(ResourceServerProperties.class)
                                    .getPermitAll())
                            .isNull();
                    AtomicInteger calls = new AtomicInteger();
                    Filter filter = application.getBean("springSecurityFilterChain", Filter.class);
                    assertFailure(
                            request(filter, "/api/public", null, calls::incrementAndGet),
                            CommonResultCodeEnum.UNAUTHENTICATED);
                    assertThat(calls).hasValue(0);
                    assertThat(request(filter, "/api/private", "valid", calls::incrementAndGet)
                                    .getStatus())
                            .isEqualTo(200);
                    assertThat(calls).hasValue(1);
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableMethodSecurity
    static class SecuritySupport {
        @Bean
        JwtDecoder jwtDecoder() {
            return token -> {
                if (token.equals("invalid")) {
                    throw new BadJwtException("sensitive decoder detail");
                }
                return Jwt.withTokenValue(token)
                        .header("alg", "RS256")
                        .subject("merchant-user")
                        .issuer("https://issuer.test")
                        .audience(List.of(token.equals("wrong-audience") ? "other" : "merchant-api"))
                        .issuedAt(Instant.now().minusSeconds(10))
                        .expiresAt(Instant.now().plusSeconds(300))
                        .claim("token_use", "access")
                        .claim("roles", List.of("USER"))
                        .build();
            };
        }

        @Bean
        SimpleMeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        ApiResultMetrics apiResultMetrics(SimpleMeterRegistry registry) {
            return new ApiResultMetrics(registry);
        }

        @Bean
        ProtectedService protectedService() {
            return new ProtectedService();
        }
    }

    static class ProtectedService {
        @PreAuthorize("hasRole('ADMIN')")
        public void adminOnly() {}
    }
}
