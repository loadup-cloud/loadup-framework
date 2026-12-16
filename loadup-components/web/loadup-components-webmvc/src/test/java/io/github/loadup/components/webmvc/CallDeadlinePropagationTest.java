/*
 * Copyright (C) 2026 LoadUp Cloud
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

import io.github.loadup.components.http.HttpCall;
import io.github.loadup.components.http.HttpCallException;
import io.github.loadup.components.http.HttpProperties;
import io.github.loadup.components.http.HttpTemplate;
import io.github.loadup.components.runtime.deadline.DeadlineContext;
import io.github.loadup.components.runtime.deployment.DeploymentIdentity;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.json.JsonMapper;

class CallDeadlinePropagationTest {

    @Test
    void callerBudgetCrossesARealServletRequestOnInternalClientsOnly() throws Exception {
        try (var context = new SpringApplicationBuilder(Fixture.class)
                .web(WebApplicationType.SERVLET)
                .run(
                        "--server.address=127.0.0.1",
                        "--server.port=0",
                        "--loadup.deployment.code=test-deployment",
                        "--spring.main.keep-alive=true",
                        "--spring.main.banner-mode=off",
                        "--logging.level.root=WARN",
                        "--management.tracing.enabled=false",
                        "--management.otlp.metrics.export.enabled=false")) {
            var metrics = new SimpleMeterRegistry();
            try {
                int port = context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
                var identity = new DeploymentIdentity("test-deployment");
                var internal = template(port, true, identity, metrics);
                try (internal) {
                    String body = internal.withDeadline(
                            Duration.ofMillis(700),
                            () -> new String(
                                    internal.exchange("internal", "deadline", HttpCall.empty())
                                            .getBody(),
                                    StandardCharsets.UTF_8));
                    var state = JsonMapper.builder().build().readValue(body, State.class);
                    assertThat(state.bound()).isTrue();
                    assertThat(state.remainingMillis()).isBetween(1L, 700L);
                }
                var external = template(port, false, identity, metrics);
                try (external) {
                    String body = external.withDeadline(
                            Duration.ofMillis(700),
                            () -> new String(
                                    external.exchange(
                                                    "external",
                                                    "deadline",
                                                    new HttpCall(
                                                            null, null, Map.of(DeadlineContext.HEADER, "300"), null))
                                            .getBody(),
                                    StandardCharsets.UTF_8));
                    assertThat(JsonMapper.builder()
                                    .build()
                                    .readValue(body, State.class)
                                    .bound())
                            .isFalse();
                }
            } finally {
                metrics.close();
            }
        }
    }

    @Test
    void callerBudgetCrossesSeparateJvmProcessOnInternalClientsOnly() throws Exception {
        Process process = startChildServer();
        try {
            int port = awaitChildPort(process);
            var metrics = new SimpleMeterRegistry();
            try {
                var identity = new DeploymentIdentity("test-deployment");
                var internal = template(port, true, identity, metrics);
                try (internal) {
                    String body = internal.withDeadline(
                            Duration.ofMillis(700),
                            () -> new String(
                                    internal.exchange("internal", "deadline", HttpCall.empty())
                                            .getBody(),
                                    StandardCharsets.UTF_8));
                    var state = JsonMapper.builder().build().readValue(body, State.class);
                    assertThat(state.bound()).isTrue();
                    assertThat(state.remainingMillis()).isBetween(1L, 700L);
                }
                var external = template(port, false, identity, metrics);
                try (external) {
                    String body = external.withDeadline(
                            Duration.ofMillis(700),
                            () -> new String(
                                    external.exchange(
                                                    "external",
                                                    "deadline",
                                                    new HttpCall(
                                                            null, null, Map.of(DeadlineContext.HEADER, "300"), null))
                                            .getBody(),
                                    StandardCharsets.UTF_8));
                    assertThat(JsonMapper.builder()
                                    .build()
                                    .readValue(body, State.class)
                                    .bound())
                            .isFalse();
                }
            } finally {
                metrics.close();
            }
        } finally {
            close(process);
        }
    }

    @Test
    void slowDownstreamJvmTimesOutAndReleasesPoolSlot() throws Exception {
        Process process = startChildServer();
        try {
            int port = awaitChildPort(process);
            var metrics = new SimpleMeterRegistry();
            try {
                var identity = new DeploymentIdentity("test-deployment");
                var client = new HttpProperties.Client(
                        URI.create("http://127.0.0.1:" + port),
                        true,
                        Duration.ofSeconds(1),
                        Duration.ofSeconds(5),
                        Duration.ofMillis(200),
                        1,
                        1,
                        1024,
                        1024L,
                        null,
                        null,
                        true,
                        null,
                        null,
                        Map.of(
                                "slow", new HttpProperties.Operation(HttpMethod.GET, "/api/slow", null),
                                "deadline", new HttpProperties.Operation(HttpMethod.GET, "/api/deadline", null)));
                var properties = new HttpProperties(Map.of("internal", client));
                var http = new HttpTemplate(
                        properties,
                        RestClient::builder,
                        JsonMapper.builder().build(),
                        null,
                        null,
                        metrics,
                        "slow-downstream",
                        identity);
                try (http) {
                    var service = http.serviceClient("internal", DeadlineProbe.class);
                    long started = System.nanoTime();
                    assertThatThrownBy(() -> http.withDeadline(Duration.ofMillis(300), service::slow))
                            .isInstanceOfSatisfying(
                                    HttpCallException.class,
                                    failure -> assertThat(failure.getKind()).isEqualTo(HttpCallException.Kind.TIMEOUT));
                    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));

                    long afterStarted = System.nanoTime();
                    String body = http.withDeadline(Duration.ofSeconds(2), service::deadline);
                    assertThat(JsonMapper.builder()
                                    .build()
                                    .readValue(body, State.class)
                                    .bound())
                            .isTrue();
                    assertThat(Duration.ofNanos(System.nanoTime() - afterStarted))
                            .isLessThan(Duration.ofSeconds(1));
                }
            } finally {
                metrics.close();
            }
        } finally {
            close(process);
        }
    }

    @Test
    void peerProcessExitDuringInFlightCallFailsAsTransportAndReleasesPoolSlot() throws Exception {
        Process process = startChildServer();
        try {
            int port = awaitChildPort(process);
            var metrics = new SimpleMeterRegistry();
            try {
                var identity = new DeploymentIdentity("test-deployment");
                var client = new HttpProperties.Client(
                        URI.create("http://127.0.0.1:" + port),
                        true,
                        Duration.ofSeconds(1),
                        Duration.ofSeconds(5),
                        Duration.ofMillis(200),
                        1,
                        1,
                        1024,
                        1024L,
                        null,
                        null,
                        true,
                        null,
                        null,
                        Map.of(
                                "slow", new HttpProperties.Operation(HttpMethod.GET, "/api/slow", null),
                                "deadline", new HttpProperties.Operation(HttpMethod.GET, "/api/deadline", null)));
                var http = new HttpTemplate(
                        new HttpProperties(Map.of("internal", client)),
                        RestClient::builder,
                        JsonMapper.builder().build(),
                        null,
                        null,
                        metrics,
                        "peer-exit",
                        identity);
                try (http;
                        var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                    var service = http.serviceClient("internal", DeadlineProbe.class);
                    var outcome = executor.submit(() -> {
                        try {
                            http.withDeadline(Duration.ofSeconds(5), service::slow);
                            return null;
                        } catch (Throwable failure) {
                            return failure;
                        }
                    });
                    Thread.sleep(Duration.ofMillis(250));
                    assertThat(outcome.isDone()).isFalse();
                    long killedAt = System.nanoTime();
                    assertThat(process.destroyForcibly().waitFor(5, TimeUnit.SECONDS))
                            .isTrue();
                    assertThat(outcome.get(3, TimeUnit.SECONDS))
                            .isInstanceOfSatisfying(
                                    HttpCallException.class,
                                    failure -> assertThat(failure.getKind())
                                            .isIn(HttpCallException.Kind.TRANSPORT, HttpCallException.Kind.CONNECTION));
                    assertThat(Duration.ofNanos(System.nanoTime() - killedAt)).isLessThan(Duration.ofSeconds(2));
                    assertThat(metrics.get("loadup.http.pool.leased").gauge().value())
                            .isZero();
                }
            } finally {
                metrics.close();
            }
        } finally {
            close(process);
        }
    }

    @Test
    void frozenDownstreamJvmStillTimesOutAndReleasesPoolSlot() throws Exception {
        Process process = startChildServer();
        try {
            int port = awaitChildPort(process);
            var metrics = new SimpleMeterRegistry();
            try {
                var identity = new DeploymentIdentity("test-deployment");
                var client = new HttpProperties.Client(
                        URI.create("http://127.0.0.1:" + port),
                        true,
                        Duration.ofSeconds(1),
                        Duration.ofSeconds(5),
                        Duration.ofMillis(200),
                        1,
                        1,
                        1024,
                        1024L,
                        null,
                        null,
                        true,
                        null,
                        null,
                        Map.of(
                                "slow", new HttpProperties.Operation(HttpMethod.GET, "/api/slow", null),
                                "deadline", new HttpProperties.Operation(HttpMethod.GET, "/api/deadline", null)));
                var http = new HttpTemplate(
                        new HttpProperties(Map.of("internal", client)),
                        RestClient::builder,
                        JsonMapper.builder().build(),
                        null,
                        null,
                        metrics,
                        "frozen-peer",
                        identity);
                try (http;
                        var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                    var service = http.serviceClient("internal", DeadlineProbe.class);
                    long started = System.nanoTime();
                    var outcome = executor.submit(() -> {
                        try {
                            http.withDeadline(Duration.ofMillis(700), service::slow);
                            return null;
                        } catch (Throwable failure) {
                            return failure;
                        }
                    });
                    Thread.sleep(Duration.ofMillis(250));
                    assertThat(outcome.isDone()).isFalse();
                    signal(process, "STOP");
                    assertThat(outcome.get(3, TimeUnit.SECONDS))
                            .isInstanceOfSatisfying(
                                    HttpCallException.class,
                                    failure -> assertThat(failure.getKind()).isEqualTo(HttpCallException.Kind.TIMEOUT));
                    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
                    assertThat(metrics.get("loadup.http.pool.leased").gauge().value())
                            .isZero();
                }
            } finally {
                metrics.close();
            }
        } finally {
            signal(process, "CONT");
            close(process);
        }
    }

    private static void signal(Process process, String signal) throws IOException, InterruptedException {
        new ProcessBuilder("kill", "-" + signal, Long.toString(process.pid()))
                .inheritIO()
                .start()
                .waitFor();
    }

    private static void close(Process process) throws IOException, InterruptedException {
        process.getOutputStream().close();
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            process.waitFor(10, TimeUnit.SECONDS);
        }
    }

    private static Process startChildServer() throws IOException {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        return new ProcessBuilder(java, "-Djava.awt.headless=true", "-cp", classpath, ChildServer.class.getName())
                .redirectErrorStream(true)
                .start();
    }

    private static int awaitChildPort(Process process) throws IOException {
        var reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        var transcript = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            transcript.append(line).append('\n');
            if (line.startsWith("PORT=")) {
                return Integer.parseInt(line.substring("PORT=".length()));
            }
        }
        throw new IllegalStateException("Child server exited before reporting a port: " + transcript);
    }

    private static HttpTemplate template(
            int port, boolean internalService, DeploymentIdentity identity, SimpleMeterRegistry metrics) {
        var client = new HttpProperties.Client(
                URI.create("http://127.0.0.1:" + port),
                internalService,
                Duration.ofSeconds(1),
                Duration.ofSeconds(2),
                Duration.ofMillis(200),
                4,
                4,
                1024,
                1024L,
                null,
                null,
                true,
                null,
                null,
                Map.of("deadline", new HttpProperties.Operation(HttpMethod.GET, "/api/deadline", null)));
        var properties = new HttpProperties(Map.of(internalService ? "internal" : "external", client));
        return new HttpTemplate(
                properties,
                RestClient::builder,
                JsonMapper.builder().build(),
                null,
                null,
                metrics,
                "propagation",
                identity);
    }

    record State(boolean bound, long remainingMillis) {}

    public interface DeadlineProbe {
        @GetExchange("/api/slow")
        String slow();

        @GetExchange("/api/deadline")
        String deadline();
    }

    static class ChildServer {
        public static void main(String[] args) throws Exception {
            try (var context = new SpringApplicationBuilder(Fixture.class)
                    .web(WebApplicationType.SERVLET)
                    .run(
                            "--server.address=127.0.0.1",
                            "--server.port=0",
                            "--loadup.deployment.code=test-deployment",
                            "--spring.main.keep-alive=true",
                            "--spring.main.banner-mode=off",
                            "--logging.level.root=OFF",
                            "--management.tracing.enabled=false",
                            "--management.otlp.metrics.export.enabled=false")) {
                int port = context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
                System.out.println("PORT=" + port);
                System.out.flush();
                System.in.read();
            }
        }
    }

    @RestController
    @ProtocolResponse
    static class Probe {
        @GetMapping("/api/deadline")
        State deadline() {
            var deadline = DeadlineContext.currentDeadlineNanos();
            return new State(
                    deadline.isPresent(),
                    deadline.isPresent() ? DeadlineContext.remainingMillis(deadline.getAsLong()) : 0);
        }

        @GetMapping("/api/slow")
        String slow() throws InterruptedException {
            Thread.sleep(Duration.ofSeconds(2));
            return "late";
        }
    }

    @EnableAutoConfiguration
    @Import(Probe.class)
    static class Fixture {}
}
