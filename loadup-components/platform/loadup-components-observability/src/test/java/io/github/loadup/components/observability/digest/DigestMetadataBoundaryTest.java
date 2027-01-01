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
package io.github.loadup.components.observability.digest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.loadup.commons.log.annotation.ServiceDigest;
import org.junit.jupiter.api.Test;

class DigestMetadataBoundaryTest {
    static class Input {
        private String value = "ok";
        private String broken;
        private String unreadable;
        static String shared;

        public String getValue() {
            return value;
        }

        public String getBroken() {
            throw new IllegalStateException();
        }
    }

    @ServiceDigest(service = "Billing", component = "channel", operation = "defaultOp")
    static class Service {
        public void inherited() {}

        @ServiceDigest(
                component = "",
                service = "Invoices",
                operation = "read",
                request = {
                    "p0.value",
                    "x=data.broken",
                    "p0.shared",
                    "p0.unreadable",
                    "x=p0.password",
                    "x=p0.a.b.c.d.e",
                    "x=p9",
                    "p0.absent",
                    "x=p1",
                    "password"
                },
                response = {"value"})
        public Input read(Input data, String password) {
            return data;
        }
    }

    @Test
    void filtersUnsafePathsAndKeepsTypeDefaults() throws Exception {
        var plain = DigestMetadata.resolve(Input.class, Input.class.getMethod("getValue"));
        assertTrue(plain.inputs().isEmpty());
        assertTrue(plain.outputs().isEmpty());
        var inherited = DigestMetadata.resolve(Service.class, Service.class.getMethod("inherited"));
        assertEquals("Billing", inherited.service());
        assertEquals("defaultOp", inherited.operation());
        var metadata =
                DigestMetadata.resolve(Service.class, Service.class.getMethod("read", Input.class, String.class));
        assertEquals("Invoices", metadata.service());
        assertEquals("read", metadata.operation());
        assertEquals("channel", metadata.component());
        assertEquals(2, metadata.inputs().size());
        for (var selection : metadata.inputs()) {
            selection.capture(new Object[] {null}, null);
            selection.capture(new Object[] {new Input()}, null);
        }
        assertEquals(1, metadata.outputs().size());
        metadata.outputs().getFirst().capture(null, new Input());
    }
}
