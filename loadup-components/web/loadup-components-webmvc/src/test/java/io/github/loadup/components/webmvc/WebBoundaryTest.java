/*
 * Copyright (C) 2027 LoadUp Cloud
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.unit.DataSize;

class WebBoundaryTest {
    @Test
    void rejectsAmbiguousDirectoriesAndExcessiveSizes() {
        for (String path : Arrays.asList(null, "api/", "/api", "/api//", "/api/../", "/%2e/")) {
            assertThrows(
                    IllegalArgumentException.class, () -> new RequestBodyLimitProperties(path, DataSize.ofBytes(10)));
        }
        for (DataSize size : Arrays.asList(null, DataSize.ofBytes(0), DataSize.ofBytes(Integer.MAX_VALUE))) {
            assertThrows(IllegalArgumentException.class, () -> new RequestBodyLimitProperties("/api/", size));
        }
    }

    @Test
    void validatesDeploymentExclusionsAndHeaderNames() {
        var config = new DeploymentCodeProperties();
        config.setHeaderName("X-Deployment");
        assertEquals("X-Deployment", config.getHeaderName());
        config.setExcludedPaths(null);
        assertTrue(config.getExcludedPaths().isEmpty());
        for (String name : Arrays.asList(null, "bad header"))
            assertThrows(IllegalArgumentException.class, () -> config.setHeaderName(name));
        for (String path : List.of("plain", "/a//b", "/a/../b"))
            assertThrows(IllegalArgumentException.class, () -> config.setExcludedPaths(List.of(path)));
    }

    @Test
    void rejectsInvalidResponseHeaderRules() {
        var headers = Map.of("X-Test", "v");
        assertThrows(IllegalArgumentException.class, () -> new ResponseHeaderProperties.Rule(null, headers));
        assertThrows(IllegalArgumentException.class, () -> new ResponseHeaderProperties.Rule(List.of(), headers));
        for (String path : Arrays.asList(null, "bad", "/a//b", "/../"))
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new ResponseHeaderProperties.Rule(Collections.singletonList(path), headers));
        var paths = List.of("/api/**");
        assertThrows(IllegalArgumentException.class, () -> new ResponseHeaderProperties.Rule(paths, null));
        assertThrows(IllegalArgumentException.class, () -> new ResponseHeaderProperties.Rule(paths, Map.of()));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ResponseHeaderProperties.Rule(paths, Collections.singletonMap(null, "v")));
        for (String value : Arrays.asList(null, "a\rb", "a\nb", "a\0b"))
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new ResponseHeaderProperties.Rule(paths, Collections.singletonMap("X-Test", value)));
    }

    @Test
    void propagatesResponseStatusForStaticAsyncAndFailedDispatches() throws Exception {
        var filter = new ExecutionContextFilter();
        for (String path : List.of("/actuator/info", "/assets/a", "/favicon.ico", "/api/test")) {
            for (int code : new int[] {200, 400, 503}) {
                var request = new MockHttpServletRequest("GET", path);
                var response = new MockHttpServletResponse();
                filter.doFilter(request, response, (req, res) -> response.setStatus(code));
                assertEquals(code, response.getStatus());
            }
        }
        var request = new MockHttpServletRequest("GET", "/api/query");
        request.setAsyncStarted(true);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> response.setStatus(202));
        assertEquals(202, response.getStatus());
    }
}
