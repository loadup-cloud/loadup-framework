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

import static io.github.loadup.commons.enums.CommonResultCodeEnum.PROCESS_FAIL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.loadup.commons.error.CommonException;
import java.time.Duration;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class TaskExecutionTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 28, 12, 0);
    private static final Duration RESERVE = Duration.ofMillis(250);

    @Test
    void preservesSubMillisecondBudgetAndRejectsExhaustedLeases() {
        var boundary = NOW.plus(RESERVE);
        assertThat(TaskExecution.requireLeaseBudget(NOW, boundary.plusNanos(1000), RESERVE, PROCESS_FAIL))
                .isEqualTo(Duration.ofNanos(1000));
        for (var expiry : new LocalDateTime[] {NOW.minusSeconds(1), NOW, boundary.minusNanos(1000), boundary}) {
            assertThatThrownBy(() -> TaskExecution.requireLeaseBudget(NOW, expiry, RESERVE, PROCESS_FAIL))
                    .isInstanceOfSatisfying(
                            CommonException.class,
                            failure -> assertThat(failure.getResultCode()).isSameAs(PROCESS_FAIL));
        }
    }

    @Test
    void cannotExtendTheLeaseWithANegativeReserve() {
        assertThatThrownBy(() -> TaskExecution.requireLeaseBudget(NOW, NOW, RESERVE.negated(), PROCESS_FAIL))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
