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
package io.github.loadup.components.serviceauth.autoconfigure;

import com.sun.net.httpserver.HttpServer;
import io.github.loadup.components.serviceauth.ServiceAccessTokens;
import io.github.loadup.components.serviceauth.ServiceAuthProperties;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ServiceAccessTokensTest {
    HttpServer server;
    final AtomicInteger requests = new AtomicInteger();
    final AtomicInteger status = new AtomicInteger(200);
    final AtomicInteger lifetimeSeconds = new AtomicInteger(300);
    final List<String> basic = new ArrayList<>();
    final List<String> bodies = new ArrayList<>();
    final MutableClock clock = new MutableClock();
    ServiceAuthProperties settings;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/oauth2/token", exchange -> {
            int request = requests.incrementAndGet();
            basic.add(exchange.getRequestHeaders().getFirst("Authorization"));
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = (status.get() == 200
                            ? "{\"access_token\":\"token-"
                                    + request
                                    + "\",\"token_type\":\"Bearer\",\"expires_in\":"
                                    + lifetimeSeconds.get()
                                    + "}"
                            : "{\"error\":\"invalid_client\",\"error_description\":\"synthetic-secret\"}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        settings = new ServiceAuthProperties();
        settings.setTokenUri("http://127.0.0.1:" + server.getAddress().getPort() + "/oauth2/token");
        settings.setAllowInsecureHttp(true);
        settings.setClientSecret("synthetic-secret");
        settings.setRegistrations(Map.of(
                "payment",
                        new ServiceAuthProperties.Registration(
                                "acquire.payment", "acquire", "payment", List.of("pay:payment:read")),
                "realtime",
                        new ServiceAuthProperties.Registration(
                                "acquire.realtime", "acquire", "realtime", List.of("pay:realtime:projection:order"))));
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void cachesPerRouteAndReacquiresOnceForConcurrentCallers() throws Exception {
        var tokens = ServiceAuthAutoConfiguration.create(settings, clock);
        for (int call = 0; call < 100; call++) {
            Assertions.assertThat(token(tokens, "acquire", "payment")).isEqualTo("token-1");
        }
        Assertions.assertThat(requests).hasValue(1);
        Assertions.assertThat(token(tokens, "acquire", "realtime")).isEqualTo("token-2");
        Assertions.assertThat(requests).hasValue(2);
        clock.now = clock.now.plusSeconds(280);
        // Spring timestamps token responses with the system clock, so account for the test clock jump.
        lifetimeSeconds.set(580);
        Callable<String> requestToken = () -> token(tokens, "acquire", "payment");
        try (var executor = Executors.newFixedThreadPool(8)) {
            for (var result : executor.invokeAll(Collections.nCopies(8, requestToken), 5, TimeUnit.SECONDS)) {
                Assertions.assertThat(result.get()).isEqualTo("token-3");
            }
        }
        Assertions.assertThat(requests).hasValue(3);
        String expected = "Basic "
                + Base64.getEncoder()
                        .encodeToString("acquire.payment:synthetic-secret".getBytes(StandardCharsets.UTF_8));
        Assertions.assertThat(basic.getFirst()).isEqualTo(expected);
        Assertions.assertThat(bodies)
                .allSatisfy(body -> Assertions.assertThat(body).contains("grant_type=client_credentials", "scope="));
        Assertions.assertThat(bodies.getFirst()).contains("scope=pay%3Apayment%3Aread");
    }

    @Test
    void unknownCallerOrAudienceCannotAcquireCredentials() {
        var tokens = ServiceAuthAutoConfiguration.create(settings, clock);
        Assertions.assertThatThrownBy(() -> token(tokens, "payment", "payment"))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThatThrownBy(() -> token(tokens, "acquire", "customer"))
                .isInstanceOf(IllegalStateException.class);
        Assertions.assertThat(requests).hasValue(0);
    }

    @Test
    void serviceAndAudienceRouteWorksWithoutDeploymentContext() {
        var tokens = ServiceAuthAutoConfiguration.create(settings, clock);
        Assertions.assertThat(tokens.token("acquire", "payment")).isEqualTo("token-1");
    }

    @Test
    void issuerFailuresAreSanitizedAndDoNotReturnAnExpiredToken() {
        var tokens = ServiceAuthAutoConfiguration.create(settings, clock);
        token(tokens, "acquire", "payment");
        clock.now = clock.now.plusSeconds(400);
        status.set(401);
        Assertions.assertThatThrownBy(() -> token(tokens, "acquire", "payment"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Service authorization unavailable")
                .hasNoCause();
        status.set(200);
        Assertions.assertThat(token(tokens, "acquire", "payment")).isEqualTo("token-3");
    }

    @Test
    void derivesMissingRegistrationIdentityFromApplicationAndRegistrationKey() {
        settings.setRegistrations(Map.of(
                "payment", new ServiceAuthProperties.Registration(null, null, null, List.of("pay:payment:read"))));
        var tokens = ServiceAuthAutoConfiguration.create(settings, clock, "acquire");
        Assertions.assertThat(tokens.token("acquire", "payment")).isEqualTo("token-1");
        String expected = "Basic "
                + Base64.getEncoder()
                        .encodeToString("acquire.default.payment:synthetic-secret".getBytes(StandardCharsets.UTF_8));
        Assertions.assertThat(basic.getFirst()).isEqualTo(expected);
    }

    @Test
    void missingScopesCannotSilentlyAcquireAnUnprivilegedToken() {
        Assertions.assertThatThrownBy(
                        () -> new ServiceAuthProperties.Registration("client", "acquire", "payment", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void insecureHttpRequiresExplicitOptIn() {
        settings.setAllowInsecureHttp(false);
        Assertions.assertThatThrownBy(() -> ServiceAuthAutoConfiguration.create(settings, clock))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static String token(ServiceAccessTokens tokens, String service, String audience) {
        return tokens.token(service, audience);
    }

    static class MutableClock extends Clock {
        Instant now = Instant.now();

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private void invalidSettings() {
        Assertions.assertThatThrownBy(() -> ServiceAuthAutoConfiguration.create(settings, clock))
                .isInstanceOf(IllegalArgumentException.class);
        Assertions.assertThat(requests.get()).isZero();
    }

    @Test
    void refusesAmbiguousEndpointsAndMissingCredentialsBeforeNetworkAccess() {
        for (String uri : List.of(
                "/token",
                "https://user@service/token",
                "https://service/token#fragment",
                "https://service/token?q=1",
                "ftp://service/token")) {
            settings.setTokenUri(uri);
            invalidSettings();
        }
        settings.setTokenUri("https://service/token");
        Assertions.assertThat(ServiceAuthAutoConfiguration.create(settings, clock))
                .isNotNull();
        Assertions.assertThat(settings.toString()).doesNotContain("synthetic-secret");
        settings.setClientSecret(null);
        invalidSettings();
        settings.setClientSecret(" ");
        invalidSettings();
        settings.setClientSecret("test");
        settings.setRegistrations(Map.of());
        invalidSettings();
    }

    @Test
    void rejectsInvalidRouteIdentitiesAndDuplicateRoutes() {
        var registration = settings.getRegistrations().get("payment");
        settings.setRegistrations(Map.of("one", registration, "two", registration));
        invalidSettings();
        for (String id : Arrays.asList(null, "", " space", "x".repeat(129), "a\tb")) {
            settings.setRegistrations(
                    Map.of("pay", new ServiceAuthProperties.Registration("client", id, "pay", List.of("read"))));
            Assertions.assertThatThrownBy(() -> ServiceAuthAutoConfiguration.create(settings, clock, id))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void limitsTimeoutsAndRejectsInvalidScopes() {
        for (Duration timeout : Arrays.asList(null, Duration.ZERO, Duration.ofMillis(-1), Duration.ofSeconds(31))) {
            settings.setConnectTimeout(timeout);
            invalidSettings();
        }
        settings.setConnectTimeout(Duration.ofSeconds(30));
        settings.setReadTimeout(Duration.ZERO);
        invalidSettings();
        Assertions.assertThatThrownBy(() -> new ServiceAuthProperties.Registration("client", "a", "b", null))
                .isInstanceOf(IllegalArgumentException.class);
        for (String scope : Arrays.asList(null, "bad scope", "bad\"scope")) {
            Assertions.assertThatThrownBy(() -> new ServiceAuthProperties.Registration(
                            "client", "a", "b", Collections.singletonList(scope)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
