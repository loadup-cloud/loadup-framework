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
package io.github.loadup.components.database;

import static io.github.loadup.commons.enums.CommonResultCodeEnum.INVALID_STATE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import io.github.loadup.commons.error.CommonException;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class TransactionGuardTest {
    @Test
    void modeOnlyCheckDoesNotRequireAJdbcBinding() {
        assertThatThrownBy(() -> TransactionGuard.requireWritable(INVALID_STATE))
                .isInstanceOfSatisfying(
                        CommonException.class,
                        failure -> assertThat(failure.getResultCode()).isSameAs(INVALID_STATE));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            TransactionGuard.requireWritable(INVALID_STATE);
            var unbound = new NamedParameterJdbcTemplate(mock(DataSource.class));
            assertThatThrownBy(() -> TransactionGuard.requireWritable(unbound, INVALID_STATE))
                    .isInstanceOf(CommonException.class);
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
            assertThatThrownBy(() -> TransactionGuard.requireWritable(INVALID_STATE))
                    .isInstanceOf(CommonException.class);
        } finally {
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void checksTransactionModeAndResourceIdentity() {
        DataSource source = mock(DataSource.class);
        var jdbc = new NamedParameterJdbcTemplate(source);
        TransactionGuard.requireAbsent(INVALID_STATE);
        assertThatThrownBy(() -> TransactionGuard.requireWritable(jdbc, INVALID_STATE))
                .isInstanceOfSatisfying(
                        CommonException.class,
                        error -> assertThat(error.getResultCode()).isSameAs(INVALID_STATE));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.bindResource(source, new Object());
        try {
            assertThatThrownBy(() -> TransactionGuard.requireAbsent(INVALID_STATE))
                    .isInstanceOf(CommonException.class);
            var other = new NamedParameterJdbcTemplate(mock(DataSource.class));
            assertThatThrownBy(() -> TransactionGuard.requireActive(other, INVALID_STATE))
                    .isInstanceOf(CommonException.class);
            TransactionGuard.requireWritable(jdbc, INVALID_STATE);
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);
            TransactionGuard.requireActive(jdbc, INVALID_STATE);
            assertThatThrownBy(() -> TransactionGuard.requireWritable(jdbc, INVALID_STATE))
                    .isInstanceOf(CommonException.class);
        } finally {
            TransactionSynchronizationManager.unbindResource(source);
            TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
