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
import java.nio.charset.StandardCharsets;
import java.util.Map;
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
}
