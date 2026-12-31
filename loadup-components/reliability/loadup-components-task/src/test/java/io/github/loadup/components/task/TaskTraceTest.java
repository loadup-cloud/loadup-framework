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
package io.github.loadup.components.task;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.transport.SenderContext;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TaskTraceTest {
    private static final String TRACE = "6acbec3337e166039902f9081f537fff";
    private static final String PARENT = "00-" + TRACE + "-1234567890abcdef-01";

    @Test
    @SuppressWarnings("unchecked")
    void publishAndRepeatedClaimsUseTheSameCarrierWithoutBaggage() {
        var registry = ObservationRegistry.create();
        registry.observationConfig().observationHandler(new ObservationHandler<Observation.Context>() {
            @Override
            public boolean supportsContext(Observation.Context context) {
                return true;
            }

            @Override
            public void onStart(Observation.Context context) {
                if (context instanceof SenderContext<?> sender) {
                    var carrier = (SenderContext<Map<String, String>>) sender;
                    carrier.getSetter().set(carrier.getCarrier(), "traceparent", PARENT);
                    carrier.getSetter().set(carrier.getCarrier(), "baggage", "private");
                    assertThat(carrier.getCarrier()).containsOnlyKeys("traceparent");
                }
            }
        });
        var stored = TaskTrace.capture(registry);
        assertThat(stored).isEqualTo(PARENT);
        assertThat(TaskTrace.traceId(stored)).isEqualTo(TRACE);
        for (int attempt = 0; attempt < 2; attempt++) {
            var receive = TaskTrace.receive(stored, registry).start();
            try {
                String link = receive.getContext().get("loadup.task.traceparent");
                assertThat(link).isEqualTo(PARENT);
            } finally {
                receive.stop();
            }
        }
    }

    @Test
    void acceptsOldIdsButNeverBuildsAParentFromInvalidData() {
        assertThat(TaskTrace.traceId(TRACE)).isEqualTo(TRACE);
        assertThat(TaskTrace.traceId(PARENT.replace("1234567890abcdef", "0000000000000000")))
                .isNull();
        assertThat(TaskTrace.traceId(PARENT + "extra")).isNull();
    }
}
