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
package io.github.loadup.components.rpc.proto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.protobuf.Timestamp;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

class RpcScalarMapperTest {
    @Test
    void preservesNanosAcrossOffsetsAndBeforeEpoch() {
        var value = OffsetDateTime.parse("1970-01-01T07:59:59.123456789+08:00");
        var wire = RpcScalarMapper.timestamp(value);
        assertEquals(-1, wire.getSeconds());
        assertEquals(123456789, wire.getNanos());
        assertEquals(wire, RpcScalarMapper.timestamp(value.toInstant()));
        assertEquals(value.toInstant(), RpcScalarMapper.instant(wire));
        assertEquals(value.toInstant(), RpcScalarMapper.offset(wire).toInstant());
        var invalid = Timestamp.newBuilder().setNanos(-1).build();
        assertThrows(IllegalArgumentException.class, () -> RpcScalarMapper.instant(invalid));
        assertThrows(IllegalArgumentException.class, () -> RpcScalarMapper.offset(invalid));
    }

    @Test
    void preservesPrecisionAndUsesPlainNotation() {
        var amount = new BigDecimal("12345678901234567890.0100");
        assertEquals(amount, RpcScalarMapper.decimal(RpcScalarMapper.decimal(amount)));
        assertEquals("1000", RpcScalarMapper.decimal(new BigDecimal("1E+3")));
        assertThrows(NumberFormatException.class, () -> RpcScalarMapper.decimal("invalid"));
    }

    @Test
    void absentScalarsStayAbsent() {
        assertNull(RpcScalarMapper.timestamp((Instant) null));
        assertNull(RpcScalarMapper.timestamp((OffsetDateTime) null));
        assertNull(RpcScalarMapper.instant(null));
        assertNull(RpcScalarMapper.offset(null));
        assertNull(RpcScalarMapper.decimal((String) null));
        assertNull(RpcScalarMapper.decimal((BigDecimal) null));
    }
}
