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
package io.github.loadup.components.http;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.contextpropagation.ObservationThreadLocalAccessor;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import org.junit.jupiter.api.Test;

class HttpDeadlineTraceTest {
    @Test
    void timedExchangeSeesParentObservationAndRestoresCaller() {
        var registry = ObservationRegistry.create();
        registry.observationConfig().observationHandler(new ObservationHandler<Observation.Context>() {
            @Override
            public boolean supportsContext(Observation.Context context) {
                return true;
            }
        });
        var accessor = ObservationThreadLocalAccessor.getInstance();
        var previous = accessor.getObservationRegistry();
        accessor.setObservationRegistry(registry);
        var request = Observation.start("incoming", registry);
        try (var scope = request.openScope()) {
            var deadline = new HttpExchangeDeadline(
                    System.nanoTime() + Duration.ofSeconds(10).toNanos());
            var metrics = new HttpPoolMetrics(null, "test").candidate("payment", null);
            var observed =
                    deadline.run(new Semaphore(1), Duration.ofSeconds(2), metrics, registry::getCurrentObservation);
            assertThat(observed).isSameAs(request);
            assertThat(registry.getCurrentObservation()).isSameAs(request);
        } finally {
            request.stop();
            accessor.setObservationRegistry(previous);
        }
        assertThat(registry.getCurrentObservation()).isNull();
    }
}
