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
package io.github.loadup.components.webmvc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.loadup.commons.result.SuccessResponse;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

class MultipartUploadTest {
    private static final String BOUNDARY = "loadup-file-boundary";
    private static final String DEPLOYMENT = "multipart-test";
    private static final int FILE_LIMIT_BYTES = 64;

    @Test
    void servletMultipartLimitReturnsApi413BeforeCallingTheUploadHandler() throws Exception {
        try (var context = new SpringApplicationBuilder(Fixture.class)
                        .web(WebApplicationType.SERVLET)
                        .run(
                                "--server.address=127.0.0.1",
                                "--server.port=0",
                                "--loadup.deployment.code=" + DEPLOYMENT,
                                "--spring.main.banner-mode=off",
                                "--management.tracing.enabled=false",
                                "--management.otlp.metrics.export.enabled=false",
                                "--spring.servlet.multipart.max-file-size=" + FILE_LIMIT_BYTES + "B",
                                "--spring.servlet.multipart.max-request-size=1KB");
                var client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(2))
                        .build()) {
            int port = context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            var endpoint = URI.create("http://127.0.0.1:" + port + "/api/files");
            var mapper = context.getBean(ObjectMapper.class);
            var controller = context.getBean(UploadController.class);

            var accepted = upload(client, endpoint, FILE_LIMIT_BYTES);
            assertThat(accepted.statusCode()).isEqualTo(200);
            assertThat(mapper.readTree(accepted.body()).path("data").asLong()).isEqualTo(FILE_LIMIT_BYTES);

            var oversized = upload(client, endpoint, FILE_LIMIT_BYTES + 1);
            assertThat(oversized.statusCode()).isEqualTo(413);
            var failure = mapper.readTree(oversized.body());
            assertThat(failure.path("result").path("code").asString()).isEqualTo("PARAM_ILLEGAL");
            assertThat(failure.path("data").isNull()).isTrue();
            assertThat(controller.calls).hasValue(1);
        }
    }

    private HttpResponse<String> upload(HttpClient client, URI endpoint, int fileSize)
            throws IOException, InterruptedException {
        String body = "--" + BOUNDARY + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"upload.txt\"\r\n"
                + "Content-Type: text/plain\r\n\r\n"
                + "x".repeat(fileSize)
                + "\r\n--" + BOUNDARY + "--\r\n";
        return client.send(
                HttpRequest.newBuilder(endpoint)
                        .timeout(Duration.ofSeconds(5))
                        .header("X-Tenant-Code", DEPLOYMENT)
                        .header("Content-Type", "multipart/form-data; boundary=" + BOUNDARY)
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Import(UploadController.class)
    static class Fixture {}

    @RestController
    static class UploadController {
        private final AtomicInteger calls = new AtomicInteger();

        @PostMapping(path = "/api/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
        SuccessResponse<Long> upload(@RequestParam("file") MultipartFile file) {
            calls.incrementAndGet();
            return SuccessResponse.of(file.getSize());
        }
    }
}
