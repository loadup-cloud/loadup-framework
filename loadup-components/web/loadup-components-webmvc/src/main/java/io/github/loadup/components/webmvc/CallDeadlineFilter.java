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

import io.github.loadup.commons.result.FailureResponse;
import io.github.loadup.components.runtime.deadline.DeadlineContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.OptionalLong;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/** Binds a bounded remaining call budget from an internal caller header for the request scope. */
public final class CallDeadlineFilter extends OncePerRequestFilter {
    static final String DEADLINE_ATTRIBUTE = CallDeadlineFilter.class.getName() + ".deadline";

    private final ObjectMapper objectMapper;

    public CallDeadlineFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Object saved = request.getAttribute(DEADLINE_ATTRIBUTE);
        long deadline;
        if (saved instanceof Long existing) {
            deadline = existing;
        } else {
            List<String> values = Collections.list(request.getHeaders(DeadlineContext.HEADER));
            if (values.isEmpty()) {
                chain.doFilter(request, response);
                return;
            }
            if (values.size() != 1) {
                writeFailure(response, DeadlineResultCodeEnum.HTTP_DEADLINE_INVALID);
                return;
            }
            OptionalLong millis = DeadlineContext.parseHeaderMillis(values.getFirst());
            if (millis.isEmpty()) {
                writeFailure(response, DeadlineResultCodeEnum.HTTP_DEADLINE_INVALID);
                return;
            }
            deadline = DeadlineContext.deadlineFromHeader(Math.toIntExact(millis.getAsLong()));
            request.setAttribute(DEADLINE_ATTRIBUTE, deadline);
        }
        if (deadline - System.nanoTime() <= 0) {
            writeFailure(response, DeadlineResultCodeEnum.HTTP_DEADLINE_EXCEEDED);
            return;
        }
        try {
            DeadlineContext.callWithin(deadline, () -> {
                chain.doFilter(request, response);
                return null;
            });
        } catch (IOException | ServletException | RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new ServletException(failure);
        }
    }

    private void writeFailure(HttpServletResponse response, DeadlineResultCodeEnum failure) throws IOException {
        response.setStatus(failure.httpStatus());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(FailureResponse.of(failure)));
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
