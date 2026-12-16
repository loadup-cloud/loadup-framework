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
package io.github.loadup.components.runtime.deadline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

class DeadlineContextTest {

    @Test
    void nestedBudgetsKeepTheEarliestDeadlineAndClearAfterCall() {
        long limit = DeadlineContext.limitFromBudget(Duration.ofSeconds(2));
        long observed = DeadlineContext.callWithin(limit, () -> {
            long inner = DeadlineContext.limitFromBudget(Duration.ofSeconds(30));
            assertThat(inner).isEqualTo(limit);
            long shorter = DeadlineContext.limitFromBudget(Duration.ofMillis(50));
            assertThat(shorter).isLessThan(limit);
            return DeadlineContext.callWithin(
                    shorter, () -> DeadlineContext.currentDeadlineNanos().orElseThrow());
        });
        assertThat(observed).isLessThan(limit);
        assertThat(DeadlineContext.currentDeadlineNanos()).isEmpty();
    }

    @Test
    void remainingBudgetIsPositiveBoundedAndExpiresAtZero() {
        long now = System.nanoTime();
        assertThat(DeadlineContext.remainingMillis(now + Duration.ofMillis(50).toNanos()))
                .isBetween(1L, 50L);
        assertThat(DeadlineContext.remainingMillis(now - 1L)).isZero();
        assertThat(DeadlineContext.remainingMillis(now + Duration.ofHours(25).toNanos()))
                .isEqualTo(DeadlineContext.MAX_MILLIS);
    }

    @Test
    void parsesOnlyPositiveBoundedIntegers() {
        assertThat(DeadlineContext.parseHeaderMillis("250")).isEqualTo(OptionalLong.of(250));
        assertThat(DeadlineContext.parseHeaderMillis("86400000")).isEqualTo(OptionalLong.of(86400000));
        for (String invalid : new String[] {null, "", "0", "-1", "01", "1.5", "abc", "86400001"}) {
            assertThat(DeadlineContext.parseHeaderMillis(invalid)).isEmpty();
        }
        assertThatThrownBy(() -> DeadlineContext.limitFromBudget(Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
