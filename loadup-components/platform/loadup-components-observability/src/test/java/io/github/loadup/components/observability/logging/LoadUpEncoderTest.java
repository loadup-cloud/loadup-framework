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
package io.github.loadup.components.observability.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.event.KeyValuePair;
import tools.jackson.databind.json.JsonMapper;

class LoadUpEncoderTest {
    private LoggingEvent event() {
        var event = new LoggingEvent();
        event.setLevel(Level.INFO);
        event.setLoggerName("io.github.loadup.components.task.TaskDispatcher");
        event.setThreadName("worker");
        event.setMessage("line one\nline two");
        event.setMDCPropertyMap(Map.of("traceId", "abc123", "authorization", "hidden"));
        return event;
    }

    @Test
    void channelRoutingRequiresAnExplicitComponent() {
        var event = event();
        event.setLoggerName("example.channel.Adapter");
        var route = new LogRoute();
        assertThat(route.getDiscriminatingValue(event)).isEqualTo("application/app");
        event.addKeyValuePair(new KeyValuePair("component", "channel"));
        event.addKeyValuePair(new KeyValuePair("logType", "digest"));
        assertThat(route.getDiscriminatingValue(event)).isEqualTo("channel/channel-digest");
    }

    @Test
    void runtimeRoutesNeverUseArbitraryPaths() {
        var event = event();
        event.addKeyValuePair(new KeyValuePair("component", "../../outside"));
        assertThat(new LogRoute().getDiscriminatingValue(event)).isEqualTo("task/task");
    }

    @Test
    void digestIsOneLineWithNestedScalarsAndOnlyAllowedContext() {
        var event = event();
        event.addKeyValuePair(new KeyValuePair("logType", "digest"));
        event.addKeyValuePair(new KeyValuePair("request", Map.of("amountMinor", 23, "password", "hidden")));
        assertThat(new LogRoute().getDiscriminatingValue(event)).isEqualTo("task/task-digest");
        var line = new String(new LoadUpEncoder().encode(event), StandardCharsets.UTF_8);
        assertThat(line).endsWith("\n").doesNotContain("hidden");
        assertThat(line.lines().count()).isEqualTo(1);
        var data = JsonMapper.builder().build().readTree(line);
        assertThat(data.get("request").get("amountMinor").asInt()).isEqualTo(23);
        assertThat(data.get("traceId").asString()).isEqualTo("abc123");
    }

    @Test
    void routesFrameworkAndLibraryLoggers() {
        var route = new LogRoute();
        assertThat(route.getKey()).isEqualTo("route");
        var names = Map.of(
                "database",
                "com.zaxxer.hikari org.mybatis org.springframework.jdbc org.flywaydb",
                "web",
                "org.springframework.web io.github.loadup.components.webmvc",
                "http",
                "org.apache.hc",
                "scheduler",
                "tech.powerjob",
                "cache",
                "org.redisson io.lettuce",
                "rpc",
                "org.apache.dubbo",
                "security",
                "org.springframework.security io.github.loadup.components.kms",
                "application",
                "io.github.loadup.components.unknown");
        names.forEach((component, prefixes) -> {
            for (String prefix : prefixes.split(" ")) {
                var e = event();
                e.setLoggerName(prefix + ".Sample");
                assertThat(LogRoute.component(e)).isEqualTo(component);
            }
        });
        for (String type : List.of("access", "slow", "digest")) {
            var e = event();
            e.addKeyValuePair(new KeyValuePair("component", 123));
            e.addKeyValuePair(new KeyValuePair("logType", type));
            e.setLoggerName("example.App");
            assertThat(route.getDiscriminatingValue(e)).isEqualTo("application/app");
            if (type.equals("digest")) continue;
            e.setLoggerName(type.equals("slow") ? "org.mybatis.Test" : "org.springframework.web.Test");
            assertThat(route.getDiscriminatingValue(e))
                    .isEqualTo(type.equals("slow") ? "database/slow-sql" : "web/access");
        }
    }

    @Test
    void redactsSecretsAndDiscardsNestedObjects() {
        var encoder = new LoadUpEncoder();
        encoder.setApplication("example");
        assertThat(encoder.headerBytes()).isNull();
        assertThat(encoder.footerBytes()).isNull();
        var e = event();
        var id = UUID.randomUUID();
        e.addKeyValuePair(new KeyValuePair("logType", "digest"));
        e.addKeyValuePair(new KeyValuePair(
                "response",
                Map.of(
                        "enabled",
                        true,
                        "id",
                        id,
                        "msg",
                        "Bearer hidden",
                        1,
                        "ignored",
                        "bad",
                        Map.of("key", "ignored"))));
        e.addKeyValuePair(new KeyValuePair("extra", Map.of("field", "ignored")));
        e.addKeyValuePair(new KeyValuePair("request", Map.of("item", "ok")));
        var failure = new IllegalArgumentException("ignored");
        failure.setStackTrace(new StackTraceElement[] {new StackTraceElement("example.Test", "run", "Test.java", 1)});
        e.setThrowableProxy(new ThrowableProxy(failure));
        assertThat(new String(encoder.encode(e), StandardCharsets.UTF_8))
                .contains("example", "[redacted]", id.toString(), "true", "IllegalArgumentException", "stackTrace")
                .doesNotContain("hidden", "ignored");
    }

    @Test
    void limitsDigestBytesAfterRemovingPayloadAndLongStack() {
        var encoder = new LoadUpEncoder();
        for (boolean stack : new boolean[] {false, true}) {
            var e = event();
            e.addKeyValuePair(new KeyValuePair("logType", "digest"));
            e.addKeyValuePair(new KeyValuePair("request", Map.of("note", "测".repeat(3000))));
            if (stack) {
                var failure = new IllegalStateException();
                failure.setStackTrace(
                        Collections.nCopies(500, new StackTraceElement("sample.Foo", "run", "Foo.java", 10))
                                .toArray(StackTraceElement[]::new));
                e.setThrowableProxy(new ThrowableProxy(failure));
            }
            var line = encoder.encode(e);
            assertThat(line.length).isLessThanOrEqualTo(8192);
            assertThat(new String(line, StandardCharsets.UTF_8))
                    .contains("truncated")
                    .doesNotContain("测", "stackTrace");
        }
    }
}
