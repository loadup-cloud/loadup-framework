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

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import io.github.loadup.commons.log.LogUtil;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.client.RestClient;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

class HttpServiceClientsTest {
    private HttpServer server;
    private HttpTemplate http;
    private SimpleMeterRegistry metrics;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> authorization = new AtomicReference<>();

    public record Value(String value) {}

    public record Envelope<T>(T data) {}

    public record Integral(long value) {}

    public interface Service {
        @PostExchange(url = "/echo", contentType = "application/json", accept = "application/json")
        Envelope<List<Value>> echo(@RequestHeader("Authorization") String token, @RequestBody Value body);

        @GetExchange("/fail")
        Value fail();

        @GetExchange("/redirect")
        Value redirect();

        @GetExchange("/slow")
        Value slow();

        @GetExchange("/chunked")
        Value chunked();

        @GetExchange("/invalid-json")
        Value invalidJson();

        @GetExchange("https://other.invalid/echo")
        Value otherOrigin();

        @GetExchange("/fractional")
        Integral fractional();
    }

    public interface ManagedService extends Service {
        @PostExchange(url = "/echo", contentType = "application/json", accept = "application/json")
        Envelope<List<Value>> send(@RequestBody Value body);
    }

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", exchange -> {
            calls.incrementAndGet();
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] request = exchange.getRequestBody().readAllBytes();
            byte[] response = ("{\"data\":[" + new String(request, StandardCharsets.UTF_8) + "]}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.createContext("/fail", exchange -> {
            calls.incrementAndGet();
            byte[] body = "sensitive remote detail".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(503, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/redirect", exchange -> {
            calls.incrementAndGet();
            exchange.getResponseHeaders().set("Location", "/echo");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/chunked", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(new byte[256]);
            exchange.close();
        });
        server.createContext("/invalid-json", exchange -> {
            byte[] body = "sensitive invalid JSON".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/fractional", exchange -> {
            byte[] body = "{\"value\":1.5}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(200);
                exchange.sendResponseHeaders(200, -1);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        metrics = new SimpleMeterRegistry();
        http = new HttpTemplate(
                config(1024, 1024, true, Duration.ofSeconds(1)),
                RestClient::builder,
                JsonMapper.builder()
                        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                        .build(),
                null,
                null,
                metrics);
    }

    @Test
    void proxyObjectMethodsAreLocalAndServiceTypesAreValidated() {
        var client = http.serviceClient("target", Service.class);
        assertThat(client.toString()).contains("Service");
        assertThat(client.hashCode()).isEqualTo(System.identityHashCode(client));
        assertThat(client.equals(client)).isTrue();
        assertThat(client.equals(new Object())).isFalse();
        assertThatThrownBy(() -> http.serviceClient("target", null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> http.serviceClient("target", String.class))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> http.serviceClient("target", PrivateService.class))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(http.serviceClient("inventory", Service.class).toString()).contains("Service");
        assertThat(calls).hasValue(0);
    }

    private interface PrivateService {}

    @Test
    void declarativeCallsRecordOperationTimerForSuccessAndFailure() {
        var client = http.serviceClient("target", Service.class);
        client.echo("Bearer token", new Value("one"));
        assertThatThrownBy(client::fail).isInstanceOf(HttpCallException.class);
        assertThat(metrics.get("loadup.http.calls")
                        .tags("client", "target", "operation", "echo", "outcome", "success")
                        .timer()
                        .count())
                .isEqualTo(1L);
        assertThat(metrics.get("loadup.http.calls")
                        .tags("client", "target", "operation", "fail", "outcome", "failure")
                        .timer()
                        .count())
                .isEqualTo(1L);
    }

    @Test
    void proxyCapturesStatusEvenWhenDecodingOrRemoteStatusFails() {
        var logger = (Logger) LogUtil.getLogger(HttpTemplate.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            var client = http.serviceClient("target", Service.class);
            assertThat(appender.list).noneMatch(event -> "Execution summary".equals(event.getFormattedMessage()));
            assertThatThrownBy(() -> http.withDeadline(Duration.ofSeconds(3), client::fail))
                    .isInstanceOf(HttpCallException.class);
            assertThatThrownBy(client::invalidJson).isInstanceOf(HttpCallException.class);
            assertThat(appender.list.stream()
                            .filter(event -> "Execution summary".equals(event.getFormattedMessage()))
                            .flatMap(event -> event.getKeyValuePairs().stream())
                            .filter(pair -> "httpStatus".equals(pair.key))
                            .map(pair -> pair.value))
                    .containsExactly(503, 200);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void declarativeJsonUsesTheSameInjectedMapperAsNamedOperations() {
        var client = http.serviceClient("target", Service.class);
        assertThatThrownBy(client::fractional).isInstanceOf(HttpCallException.class);
    }

    private HttpProperties config(
            int requestLimit, long responseLimit, boolean privateAddresses, Duration readTimeout) {
        return config(requestLimit, responseLimit, privateAddresses, readTimeout, false);
    }

    private HttpProperties config(
            int requestLimit, long responseLimit, boolean privateAddresses, Duration readTimeout, boolean internal) {
        return new HttpProperties(Map.of(
                "target",
                new HttpProperties.Client(
                        URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                        internal,
                        Duration.ofSeconds(1),
                        readTimeout,
                        Duration.ofSeconds(1),
                        2,
                        2,
                        requestLimit,
                        responseLimit,
                        null,
                        null,
                        privateAddresses,
                        null,
                        Map.of(),
                        Map.of())));
    }

    @AfterEach
    void stop() {
        if (http != null) {
            http.close();
        }
        if (metrics != null) {
            metrics.close();
        }
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void decodesGenericJsonAndUsesTheCurrentTokenWithoutOperationUrls() {
        var client = http.serviceClient("target", Service.class);
        assertThat(client.echo("Bearer first", new Value("one")).data()).containsExactly(new Value("one"));
        assertThat(authorization.get()).isEqualTo("Bearer first");
        client.echo("Bearer rotated", new Value("two"));
        assertThat(authorization.get()).isEqualTo("Bearer rotated");
    }

    @Test
    void credentialsStayBoundToTheirProxyAcrossRefreshAndDelegatedCalls() {
        http.refresh(config(1024, 1024, true, Duration.ofSeconds(1), true));
        var token = new AtomicReference<>("service-first");
        var managed = http.authenticatedServiceClient("target", ManagedService.class, token::get);
        var other = http.authenticatedServiceClient("target", ManagedService.class, () -> "other-service");
        var delegated = http.serviceClient("target", ManagedService.class);

        var value = new Value("one");
        assertThat(managed.send(value).data()).containsExactly(value);
        assertThat(authorization.get()).isEqualTo("Bearer service-first");
        other.send(value);
        assertThat(authorization.get()).isEqualTo("Bearer other-service");
        delegated.echo("Bearer merchant", value);
        assertThat(authorization.get()).isEqualTo("Bearer merchant");
        delegated.send(value);
        assertThat(authorization.get()).isNull();

        token.set("service-renewed");
        http.refresh(config(1024, 1024, true, Duration.ofSeconds(1), true));
        managed.send(value);
        assertThat(authorization.get()).isEqualTo("Bearer service-renewed");
    }

    @Test
    void equalSuppliersStillBelongToDifferentReturnedProxies() {
        http.refresh(config(1024, 1024, true, Duration.ofSeconds(1), true));
        class Token implements Supplier<String> {
            private final String value;

            Token(String value) {
                this.value = value;
            }

            @Override
            public String get() {
                return value;
            }

            @Override
            public boolean equals(Object other) {
                return other instanceof Token;
            }

            @Override
            public int hashCode() {
                return 1;
            }
        }
        var first = http.authenticatedServiceClient("target", ManagedService.class, new Token("first"));
        var second = http.authenticatedServiceClient("target", ManagedService.class, new Token("second"));
        first.send(new Value("one"));
        assertThat(authorization.get()).isEqualTo("Bearer first");
        second.send(new Value("two"));
        assertThat(authorization.get()).isEqualTo("Bearer second");
    }

    @Test
    void checksOriginAndExplicitCredentialsBeforeAcquiringAServiceToken() {
        var acquisitions = new AtomicInteger();
        assertThatThrownBy(() -> http.authenticatedServiceClient("target", ManagedService.class, () -> "token"))
                .isInstanceOf(IllegalArgumentException.class);
        http.refresh(config(1024, 1024, true, Duration.ofSeconds(1), true));
        var managed = http.authenticatedServiceClient("target", ManagedService.class, () -> {
            acquisitions.incrementAndGet();
            return "token";
        });

        assertThatThrownBy(() -> managed.echo("Bearer merchant", new Value("one")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(managed::otherOrigin).isInstanceOf(IllegalArgumentException.class);
        assertThat(acquisitions).hasValue(0);
        assertThat(calls).hasValue(0);
    }

    @Test
    void credentialFailureIsSanitizedAndBusinessFailureDoesNotResendTheRequest() {
        http.refresh(config(1024, 1024, true, Duration.ofSeconds(1), true));
        var unavailable = http.authenticatedServiceClient("target", ManagedService.class, () -> {
            throw new IllegalStateException("synthetic sensitive detail");
        });
        assertThatThrownBy(() -> unavailable.send(new Value("one")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("HTTP service authorization unavailable")
                .hasNoCause();
        assertThat(calls).hasValue(0);

        var managed = http.authenticatedServiceClient("target", ManagedService.class, () -> "token");
        assertThatThrownBy(managed::fail).isInstanceOf(HttpCallException.class);
        assertThat(calls).hasValue(1);
    }

    @Test
    void failuresAndRedirectsAreSafeAndNeverAutomaticallyRetried() {
        var client = http.serviceClient("target", Service.class);
        assertThatThrownBy(client::fail)
                .isInstanceOf(HttpCallException.class)
                .hasMessageNotContaining("sensitive remote detail");
        assertThat(calls.get()).isEqualTo(1);
        assertThatThrownBy(client::redirect).isInstanceOf(HttpCallException.class);
        assertThat(calls.get()).isEqualTo(2);
        assertThatThrownBy(client::otherOrigin).isInstanceOf(IllegalArgumentException.class);
        assertThat(calls.get()).isEqualTo(2);
        assertThatThrownBy(client::invalidJson)
                .isInstanceOf(HttpCallException.class)
                .hasMessageNotContaining("sensitive invalid JSON");
    }

    @Test
    void existingProxyFollowsRefreshAndEnforcesBothSizeLimits() {
        var client = http.serviceClient("target", Service.class);
        client.echo("Bearer first", new Value("one"));
        http.refresh(config(8, 1024, true, Duration.ofSeconds(1)));
        assertThatThrownBy(() -> client.echo("Bearer second", new Value("too large")))
                .isInstanceOf(HttpCallException.class);
        assertThat(calls.get()).isEqualTo(1);
        http.refresh(config(1024, 8, true, Duration.ofSeconds(1)));
        assertThatThrownBy(() -> client.echo("Bearer second", new Value("one"))).isInstanceOf(HttpCallException.class);
        assertThatThrownBy(client::chunked).isInstanceOf(HttpCallException.class);
        http.refresh(config(1024, 1024, true, Duration.ofSeconds(1)));
        assertThat(client.echo("Bearer third", new Value("three")).data()).containsExactly(new Value("three"));
    }

    @Test
    void configuredTimeoutPrivateAddressPolicyAndShutdownApplyToServices() {
        var client = http.serviceClient("target", Service.class);
        http.refresh(config(1024, 1024, true, Duration.ofMillis(20)));
        assertThatThrownBy(client::slow).isInstanceOf(HttpCallException.class);
        http.refresh(config(1024, 1024, false, Duration.ofSeconds(1)));
        assertThatThrownBy(() -> client.echo("Bearer token", new Value("one"))).isInstanceOf(HttpCallException.class);
        http.close();
        assertThatThrownBy(() -> client.echo("Bearer token", new Value("one")))
                .isInstanceOf(IllegalStateException.class);
    }
}
