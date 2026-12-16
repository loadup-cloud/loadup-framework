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
package io.github.loadup.components.http;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.http.HttpMethod;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfSystemProperty(named = "loadup.latency.probe", matches = "true")
class HttpTemplateLatencyProbeTest {

    @Test
    void reportsNormalAndSaturatedPoolLatency() throws Exception {
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/fast", exchange -> {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.createContext("/delayed", exchange -> {
            try {
                Thread.sleep(Duration.ofMillis(15));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            var normal = measure(port, "/fast", 300, 1);
            var saturated = measure(port, "/delayed", 320, 8);
            System.out.printf("HTTP_LATENCY normal=%s saturated=%s%n", normal, saturated);
            assertThat(normal.total()).isEqualTo(300);
            assertThat(saturated.total()).isEqualTo(320);
            assertThat(normal.p99Micros()).isLessThan(Duration.ofSeconds(1).toNanos() / 1000);
            assertThat(saturated.p99Micros()).isLessThan(Duration.ofSeconds(5).toNanos() / 1000);
        } finally {
            server.stop(0);
        }
    }

    private static Stats measure(int port, String path, int requests, int concurrency) throws Exception {
        var metrics = new SimpleMeterRegistry();
        var client = new HttpProperties.Client(
                URI.create("http://127.0.0.1:" + port),
                true,
                Duration.ofSeconds(1),
                Duration.ofSeconds(5),
                Duration.ofSeconds(5),
                1,
                1,
                1024,
                1024L,
                null,
                null,
                true,
                null,
                null,
                Map.of("probe", new HttpProperties.Operation(HttpMethod.GET, path, null)));
        try (var http = new HttpTemplate(
                new HttpProperties(Map.of("probe", client)),
                RestClient::builder,
                JsonMapper.builder().build(),
                null,
                null,
                metrics,
                "latency-probe",
                null)) {
            for (int i = 0; i < 20; i++) {
                http.exchange("probe", "probe", HttpCall.empty());
            }
            var samples = Collections.synchronizedList(new ArrayList<Long>());
            int perThread = requests / concurrency;
            var executor = Executors.newVirtualThreadPerTaskExecutor();
            try {
                var futures = new ArrayList<Future<?>>();
                for (int thread = 0; thread < concurrency; thread++) {
                    futures.add(executor.submit(() -> {
                        for (int i = 0; i < perThread; i++) {
                            long started = System.nanoTime();
                            http.exchange("probe", "probe", HttpCall.empty());
                            samples.add(TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - started));
                        }
                    }));
                }
                for (var future : futures) {
                    future.get();
                }
            } finally {
                executor.shutdownNow();
            }
            return Stats.from(samples);
        } finally {
            metrics.close();
        }
    }

    record Stats(int total, long p50Micros, long p95Micros, long p99Micros, long maxMicros) {
        static Stats from(List<Long> values) {
            var sorted = new ArrayList<>(values);
            Collections.sort(sorted);
            int total = sorted.size();
            return new Stats(
                    total,
                    percentile(sorted, 50),
                    percentile(sorted, 95),
                    percentile(sorted, 99),
                    sorted.get(total - 1));
        }

        private static long percentile(List<Long> sorted, int percentile) {
            int rank = (int) Math.ceil(percentile / 100.0 * sorted.size());
            return sorted.get(Math.max(1, rank) - 1);
        }
    }
}
