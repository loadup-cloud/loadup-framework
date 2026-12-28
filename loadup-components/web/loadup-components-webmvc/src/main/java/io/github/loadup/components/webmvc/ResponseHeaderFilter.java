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

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Applies host-configured response headers before the request reaches Spring Security and MVC.
 *
 * <p>Filter order places this filter ahead of the Spring Security chain, so its {@code
 * Cache-Control} and {@code Referrer-Policy} values win over Spring Security's default header
 * writers. Headers are also re-applied on error and async dispatches using the original request
 * URI.
 */
public final class ResponseHeaderFilter extends OncePerRequestFilter {

    private final List<ResponseHeaderProperties.Rule> rules;
    private final AntPathMatcher matcher = new AntPathMatcher();

    public ResponseHeaderFilter(ResponseHeaderProperties properties) {
        this.rules = List.copyOf(properties.rules());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        applyHeaders(request, response);
        chain.doFilter(request, response);
    }

    private void applyHeaders(HttpServletRequest request, HttpServletResponse response) {
        if (rules.isEmpty()) {
            return;
        }
        String path = pathWithinApplication(request);
        for (ResponseHeaderProperties.Rule rule : rules) {
            if (matches(rule, path)) {
                rule.headers().forEach(response::setHeader);
            }
        }
    }

    private boolean matches(ResponseHeaderProperties.Rule rule, String path) {
        for (String pattern : rule.paths()) {
            if (matcher.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }

    private String pathWithinApplication(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (request.getDispatcherType() == DispatcherType.ERROR) {
            Object original = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
            if (original instanceof String value && !value.isEmpty()) {
                uri = value;
            }
        }
        if (uri == null) {
            return "/";
        }
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        return uri.isEmpty() ? "/" : uri;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }
}
