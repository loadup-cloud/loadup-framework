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

import io.github.loadup.commons.error.CommonException;
import io.github.loadup.commons.result.ResultCode;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Checks the current transaction without starting or changing it. */
public final class TransactionGuard {
    private TransactionGuard() {}

    public static void requireAbsent(ResultCode error) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new CommonException(error);
        }
    }

    /** Check transaction mode only. JDBC callers must also verify the bound data source. */
    public static void requireWritable(ResultCode error) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new CommonException(error);
        }
    }

    public static void requireActive(NamedParameterJdbcTemplate jdbc, ResultCode error) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new CommonException(error);
        }
        requireBound(jdbc, error);
    }

    public static void requireWritable(NamedParameterJdbcTemplate jdbc, ResultCode error) {
        requireWritable(error);
        requireBound(jdbc, error);
    }

    private static void requireBound(NamedParameterJdbcTemplate jdbc, ResultCode error) {
        var source = jdbc.getJdbcTemplate().getDataSource();
        if (source == null || !TransactionSynchronizationManager.hasResource(source)) {
            throw new CommonException(error);
        }
    }
}
