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

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.encoder.EncoderBase;
import io.github.loadup.commons.log.DigestLog;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.databind.json.JsonMapper;

/** One UTF-8 JSON object per physical line. Never serialize arbitrary arguments or MDC entries. */
public final class LoadUpEncoder extends EncoderBase<ILoggingEvent> {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern PRIVATE = Pattern.compile(
            "(?i)(bearer\\s|password|passwd|authorization|cookie|secret|token|api[_-]?key|private[_-]?key|paymentCode|authCode|captcha|otp=|signature[=:]|验证码)");
    private static final Pattern CONTACT =
            Pattern.compile("[^\\s@]{1,128}@[^\\s@]+|(?<![0-9])(?:\\+?86[- ]?)?1[3-9][0-9]{9}(?![0-9])");
    private String application = "unknown";

    public void setApplication(String application) {
        this.application = application;
    }

    private static String safe(String text) {
        if (PRIVATE.matcher(text).find()) return "[redacted]";
        return CONTACT.matcher(text.substring(0, Math.min(text.length(), 8192))).replaceAll("***");
    }

    private static void put(Map<String, Object> map, String key, Object value) {
        if (!DigestLog.allowed(key) || map.containsKey(key)) return;
        if (value instanceof String text) map.put(key, safe(text));
        else if (value instanceof Number || value instanceof Boolean || value instanceof java.util.UUID)
            map.put(key, value);
        else if (value instanceof Map<?, ?> fields && ("request".equals(key) || "response".equals(key))) {
            Map<String, Object> nested = new LinkedHashMap<>();
            fields.forEach((name, item) -> {
                if (name instanceof String field && !(item instanceof Map)) put(nested, field, item);
            });
            map.put(key, nested);
        }
    }

    @Override
    public byte[] encode(ILoggingEvent event) {
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            String component = LogRoute.component(event);
            String type = LogRoute.type(event, component);
            data.put("timestamp", Instant.ofEpochMilli(event.getTimeStamp()).toString());
            data.put("level", event.getLevel().toString());
            data.put("application", application);
            data.put("component", component);
            data.put("logType", type);
            data.put("thread", safe(String.valueOf(event.getThreadName())));
            String logger = event.getLoggerName();
            data.put("logger", logger.substring(logger.lastIndexOf('.') + 1));
            for (String key : List.of("traceId", "spanId", "originTraceId", "requestId", "orderId", "paymentId")) {
                put(data, key, event.getMDCPropertyMap().get(key));
            }
            data.put("message", safe(String.valueOf(event.getFormattedMessage())));
            if (!"runtime".equals(type) && event.getKeyValuePairs() != null) {
                for (var pair : event.getKeyValuePairs()) put(data, pair.key, pair.value);
            }
            var error = event.getThrowableProxy();
            if (error != null) {
                String exception = error.getClassName();
                data.put("exceptionType", exception.substring(exception.lastIndexOf('.') + 1));
                StringBuilder frames = new StringBuilder();
                for (var frame : error.getStackTraceElementProxyArray()) {
                    if (frames.length() >= 8192) break;
                    frames.append(frame).append('\n');
                }
                data.put("stackTrace", frames.toString());
            }
            byte[] line = line(data);
            if ("digest".equals(type) && line.length > 8192) {
                data.remove("request");
                data.remove("response");
                data.put("truncated", true);
                line = line(data);
                if (line.length > 8192) {
                    data.keySet()
                            .retainAll(List.of(
                                    "timestamp",
                                    "application",
                                    "level",
                                    "logType",
                                    "component",
                                    "elapsedMs",
                                    "outcome",
                                    "truncated"));
                    line = line(data);
                }
            }
            return line;
        } catch (RuntimeException ignored) {
            return "{\"message\":\"Log encoding failed\"}\n".getBytes(StandardCharsets.UTF_8);
        }
    }

    private static byte[] line(Map<String, Object> data) {
        return (JSON.writeValueAsString(data) + "\n").getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public byte[] headerBytes() {
        return null;
    }

    @Override
    public byte[] footerBytes() {
        return null;
    }
}
