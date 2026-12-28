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
package io.github.loadup.components.runtime.internalapi;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Matches internal service API paths against the shared built-in and configured prefixes. */
public final class InternalApiPathMatcher {
    public static final String DEFAULT_PREFIX = "/api/internal";
    public static final InternalApiPathMatcher DEFAULT = new InternalApiPathMatcher(List.of());

    private final List<String> prefixes;

    public InternalApiPathMatcher(List<String> configuredPrefixes) {
        Set<String> normalized = new LinkedHashSet<>();
        normalized.add(DEFAULT_PREFIX);
        if (configuredPrefixes != null) {
            for (String prefix : configuredPrefixes) {
                if (prefix == null || prefix.isBlank()) {
                    continue;
                }
                normalized.add(normalize(prefix));
            }
        }
        this.prefixes = List.copyOf(new ArrayList<>(normalized));
    }

    public boolean matches(String requestUri, String contextPath) {
        if (requestUri == null) {
            return false;
        }
        String path = requestUri;
        if (contextPath != null && !contextPath.isEmpty() && !"/".equals(contextPath)) {
            if (path.equals(contextPath)) {
                return false;
            }
            if (path.startsWith(contextPath + "/")) {
                path = path.substring(contextPath.length());
            }
        }
        return matchesPath(path);
    }

    public boolean matchesPath(String path) {
        if (path == null) {
            return false;
        }
        for (String prefix : prefixes) {
            if (path.equals(prefix) || path.startsWith(prefix + "/")) {
                return true;
            }
        }
        return false;
    }

    public List<String> prefixes() {
        return prefixes;
    }

    private static String normalize(String prefix) {
        if (prefix.contains("//") || prefix.contains("..") || !prefix.equals(prefix.trim())) {
            throw new IllegalArgumentException("Invalid internal path prefix");
        }
        String normalized = prefix;
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.isEmpty() || !normalized.startsWith("/")) {
            throw new IllegalArgumentException("Invalid internal path prefix");
        }
        return normalized;
    }
}
