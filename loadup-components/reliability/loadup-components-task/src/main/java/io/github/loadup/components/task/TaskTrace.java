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

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.transport.Kind;
import io.micrometer.observation.transport.SenderContext;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/** The task carrier persists only traceparent, never HTTP headers, baggage, or security context. */
final class TaskTrace {
    private static final Pattern PARENT =
            Pattern.compile("00-(?!0{32}-)[0-9a-f]{32}-(?!0{16}-)[0-9a-f]{16}-[0-9a-f]{2}");
    private static final Pattern ID = Pattern.compile("(?:[a-fA-F0-9]{16}|[a-fA-F0-9]{32})");

    private TaskTrace() {}

    static String traceId(String carrier) {
        if (carrier == null) return null;
        if (PARENT.matcher(carrier).matches()) return carrier.substring(3, 35);
        return ID.matcher(carrier).matches() ? carrier : null;
    }

    static String capture(ObservationRegistry registry) {
        var context = new SenderContext<Map<String, String>>(
                (carrier, key, value) -> {
                    if ("traceparent".equalsIgnoreCase(key)) carrier.put("traceparent", value);
                },
                Kind.PRODUCER);
        context.setCarrier(new HashMap<>());
        var send = Observation.createNotStarted("loadup.task.publish", () -> context, registry)
                .start();
        try {
            String parent = context.getCarrier().get("traceparent");
            if (parent != null && PARENT.matcher(parent).matches()) return parent;
            return traceId(MDC.get("traceId"));
        } finally {
            send.stop();
        }
    }

    static Observation receive(String parent, ObservationRegistry registry) {
        var context = new Observation.Context();
        if (parent != null && PARENT.matcher(parent).matches()) {
            context.put("loadup.task.traceparent", parent);
        }
        return Observation.createNotStarted("loadup.task.handle", () -> context, registry);
    }
}
