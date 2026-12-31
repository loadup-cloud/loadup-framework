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
import ch.qos.logback.core.sift.AbstractDiscriminator;
import java.util.Set;

/** Only these finite routes may create files. Never interpolate arbitrary MDC or request data. */
public final class LogRoute extends AbstractDiscriminator<ILoggingEvent> {
    private static final Set<String> COMPONENTS = Set.of(
            "task",
            "scheduler",
            "http",
            "rpc",
            "cache",
            "lock",
            "security",
            "database",
            "web",
            "dfs",
            "kv",
            "configcenter",
            "extension",
            "runtime",
            "observability",
            "asyncresult",
            "globalunique",
            "resilience4j",
            "springdoc",
            "channel",
            "service",
            "sequence");
    private static final Set<String> DIGESTS = Set.of("service", "task", "scheduler", "http", "rpc", "channel");

    @Override
    public String getKey() {
        return "route";
    }

    static String component(ILoggingEvent event) {
        String name = event.getLoggerName();
        if (event.getKeyValuePairs() != null) {
            for (var pair : event.getKeyValuePairs()) {
                if ("component".equals(pair.key) && pair.value instanceof String value && COMPONENTS.contains(value)) {
                    return value;
                }
            }
        }
        if (name.startsWith("io.github.loadup.components.")) {
            String part =
                    name.substring("io.github.loadup.components.".length()).split("\\.", 2)[0];
            return switch (part) {
                case "webmvc" -> "web";
                case "signature",
                        "authorization",
                        "captcha",
                        "oauth",
                        "authserver",
                        "resourceserver",
                        "kms",
                        "serviceauth" -> "security";
                default -> COMPONENTS.contains(part) ? part : "application";
            };
        }
        if (name.startsWith("io.github.loadup.payment.channel.")) return "channel";
        if (name.startsWith("com.zaxxer.hikari.")
                || name.startsWith("org.mybatis.")
                || name.startsWith("org.springframework.jdbc.")
                || name.startsWith("org.flywaydb.")) return "database";
        if (name.startsWith("tech.powerjob.")) return "scheduler";
        if (name.startsWith("org.springframework.web.")) return "web";
        if (name.startsWith("org.apache.hc.")) return "http";
        if (name.startsWith("org.redisson.") || name.startsWith("io.lettuce.")) return "cache";
        if (name.startsWith("org.apache.dubbo.")) return "rpc";
        if (name.startsWith("org.springframework.security.")) return "security";
        return "application";
    }

    static String type(ILoggingEvent event, String component) {
        if (event.getKeyValuePairs() != null) {
            for (var pair : event.getKeyValuePairs()) {
                if (!"logType".equals(pair.key)) continue;
                if ("digest".equals(pair.value) && DIGESTS.contains(component)) return "digest";
                if ("access".equals(pair.value) && "web".equals(component)) return "access";
                if ("slow".equals(pair.value) && "database".equals(component)) return "slow";
            }
        }
        return "runtime";
    }

    @Override
    public String getDiscriminatingValue(ILoggingEvent event) {
        String component = component(event);
        String file = switch (type(event, component)) {
            case "access" -> "access";
            case "slow" -> "slow-sql";
            case "digest" -> component + "-digest";
            default -> "application".equals(component) ? "app" : component;
        };
        return component + "/" + file;
    }
}
