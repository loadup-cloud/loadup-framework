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
package io.github.loadup.commons.log;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.slf4j.event.Level;

/** A synchronous execution scope. Only explicitly selected scalar values cross the logging boundary. */
public final class DigestLog implements AutoCloseable {
    private static final ThreadLocal<DigestLog> CURRENT = new ThreadLocal<>();
    private static final Pattern NAME = Pattern.compile("[a-zA-Z][a-zA-Z0-9_]{0,63}");
    private static final Pattern PRIVATE = Pattern.compile(
            "(?i).*?(password|passwd|token|secret|credential|authorization|cookie|key|signature|codeValue|otp|captcha|verificationCode|paymentCode|authCode|smsCode|verifyCode|securityCode|accessCode|inputRef|accountScopeHash|card|cvv|pin|payload|body|originalMessage|rawMessage|interaction|raw|phone|mobile|email|identityNumber).*");
    private static final Pattern BUSINESS_ID = Pattern.compile("[a-zA-Z0-9_.:-]{1,64}");
    private final Map<String, String> saved = new LinkedHashMap<>();
    private Map<String, String> inheritedIds;
    private boolean ambiguousIds;
    private final DigestLog previous = CURRENT.get();
    private final Map<String, Object> fields = new LinkedHashMap<>();
    private final Map<String, Object> request = new LinkedHashMap<>();
    private final Map<String, Object> response = new LinkedHashMap<>();
    private final Class<?> source;
    private final long started = System.nanoTime();
    private String outcome = "SYS_FAILURE";
    private String code = "SYS_ERROR";

    private DigestLog(Class<?> source, String component, String operation) {
        this.source = source;
        fields.put("component", component);
        fields.put("logType", "web".equals(component) ? "access" : "digest");
        field("operation", operation);
        CURRENT.set(this);
    }

    public static DigestLog open(Class<?> source, String component, String operation) {
        return new DigestLog(source, component, operation);
    }

    public static boolean allowed(String name) {
        return name != null
                && NAME.matcher(name).matches()
                && !PRIVATE.matcher(name.replace("_", "")).matches();
    }

    public static void request(String key, Object value) {
        var log = CURRENT.get();
        if (log != null) log.add(log.request, key, value);
    }

    public static void response(String key, Object value) {
        var log = CURRENT.get();
        if (log != null) log.add(log.response, key, value);
    }

    private void add(Map<String, Object> target, String key, Object value) {
        if (!allowed(key) || value == null) return;
        if (target.size() >= 20) {
            fields.put("truncated", true);
            return;
        }
        if (value instanceof Enum<?> item) value = item.name();
        if (value instanceof String text) {
            if (text.length() > 256) fields.put("truncated", true);
            value = text.substring(0, Math.min(text.length(), 256));
        } else if (!(value instanceof Boolean
                || value instanceof Integer
                || value instanceof Long
                || value instanceof Double
                || value instanceof java.math.BigDecimal
                || value instanceof java.util.UUID)) {
            return;
        }
        target.put(key, value);
        if (("orderId".equals(key) || "paymentId".equals(key))
                && value instanceof String id
                && BUSINESS_ID.matcher(id).matches()) {
            if (!saved.containsKey(key)) saved.put(key, MDC.get(key));
            MDC.put(key, id);
            fields.put(key, id);
        }
    }

    public DigestLog field(String key, Object value) {
        if (!fields.containsKey(key) && !"request".equals(key) && !"response".equals(key)) add(fields, key, value);
        return this;
    }

    // Only inherit a single unambiguous pair. Never extend a child MDC scope.
    private void inheritIds(DigestLog child) {
        if (ambiguousIds || child.saved.isEmpty()) return;
        Map<String, String> ids = new LinkedHashMap<>();
        child.saved.keySet().forEach(key -> ids.put(key, (String) child.fields.get(key)));
        if (inheritedIds != null && !inheritedIds.equals(ids)) {
            ambiguousIds = true;
            inheritedIds = null;
        } else {
            inheritedIds = ids;
        }
    }

    public void result(String outcome, String code) {
        this.outcome = outcome;
        this.code = code;
    }

    public void success() {
        result("SUCCESS", "SUCCESS");
    }

    @Override
    public void close() {
        if (CURRENT.get() != this) return;
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
        try {
            if (inheritedIds != null && !fields.containsKey("orderId") && !fields.containsKey("paymentId")) {
                fields.putAll(inheritedIds);
            }
            fields.put("elapsedMs", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            fields.put("outcome", outcome);
            fields.put("code", code);
            if (!request.isEmpty()) fields.put("request", Map.copyOf(request));
            if (!response.isEmpty()) fields.put("response", Map.copyOf(response));
            Level level = switch (outcome) {
                case "SYS_FAILURE" -> Level.ERROR;
                case "SKIPPED", "UNKNOWN" -> Level.WARN;
                default -> Level.INFO;
            };
            var event = LogUtil.getLogger(source).atLevel(level);
            fields.forEach(event::addKeyValue);
            event.log("Execution summary");
        } catch (RuntimeException ignored) {
            // Diagnostics must never replace a business result or exception.
        } finally {
            saved.forEach((key, value) -> {
                if (value == null) MDC.remove(key);
                else MDC.put(key, value);
            });
            if (previous != null && "web".equals(previous.fields.get("component"))) {
                previous.inheritIds(this);
            }
        }
    }
}
