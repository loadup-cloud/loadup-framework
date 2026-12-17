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
package io.github.loadup.components.database.auditing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class ClockDateTimeProviderTest {
    @Test
    void returnsLocalDateTimeInTheSharedClockZone() {
        var clock = Clock.fixed(Instant.parse("2026-12-17T08:30:00Z"), ZoneId.of("Asia/Shanghai"));
        assertThat(new ClockDateTimeProvider(clock).getNow()).contains(LocalDateTime.of(2026, 12, 17, 16, 30));
    }
}
