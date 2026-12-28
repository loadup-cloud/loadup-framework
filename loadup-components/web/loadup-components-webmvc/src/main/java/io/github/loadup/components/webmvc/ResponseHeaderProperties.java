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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Path-scoped HTTP response headers configured by the host application.
 *
 * <p>Rules are applied in declaration order before the request enters the handler chain. An empty
 * rule list leaves every response untouched.
 *
 * @param rules ordered path and header pairs
 */
@ConfigurationProperties(prefix = "loadup.webmvc.response-headers")
public record ResponseHeaderProperties(List<Rule> rules) {

    public ResponseHeaderProperties {
        rules = rules == null ? List.of() : List.copyOf(rules);
    }

    /**
     * One response header rule.
     *
     * @param paths Ant path patterns within the application
     * @param headers response headers set when any pattern matches
     */
    public record Rule(List<String> paths, Map<String, String> headers) {
        private static final Pattern HEADER_NAME = Pattern.compile("[A-Za-z0-9!#$%&'*+.^_`|~-]{1,128}");
        private static final Pattern PATH = Pattern.compile("/[A-Za-z0-9._~!$&'()*+,;=:@/{}*-]*");

        public Rule {
            if (paths == null || paths.isEmpty()) {
                throw new IllegalArgumentException("Response header rule requires at least one path");
            }
            paths = paths.stream()
                    .map(path -> {
                        if (path == null
                                || !PATH.matcher(path).matches()
                                || path.contains("//")
                                || path.contains("..")) {
                            throw new IllegalArgumentException(
                                    "Response header path must be an absolute application path: " + path);
                        }
                        return path;
                    })
                    .toList();
            if (headers == null || headers.isEmpty()) {
                throw new IllegalArgumentException("Response header rule requires at least one header");
            }
            Map<String, String> copy = new LinkedHashMap<>();
            headers.forEach((name, value) -> {
                if (name == null || !HEADER_NAME.matcher(name).matches()) {
                    throw new IllegalArgumentException("Response header name is not a valid HTTP token");
                }
                if (value == null || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0 || value.indexOf('\0') >= 0) {
                    throw new IllegalArgumentException("Response header value is not valid: " + name);
                }
                copy.put(name, value);
            });
            headers = Collections.unmodifiableMap(copy);
        }
    }
}
