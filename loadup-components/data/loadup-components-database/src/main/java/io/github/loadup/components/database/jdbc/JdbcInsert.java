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
package io.github.loadup.components.database.jdbc;

import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.function.IntSupplier;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Executes an insert whose caller can handle a duplicate key without aborting its transaction. */
public final class JdbcInsert {
    private JdbcInsert() {}

    public static int ifAbsent(NamedParameterJdbcTemplate jdbc, String key, String sql, SqlParameterSource args) {
        return ifAbsent(jdbc.getJdbcOperations(), key, () -> jdbc.update(sql, args));
    }

    public static int ifAbsent(JdbcOperations jdbc, String key, String sql, Object... args) {
        return ifAbsent(jdbc, key, () -> jdbc.update(sql, args));
    }

    public static int ifAbsent(JdbcOperations jdbc, String key, IntSupplier insert) {
        try {
            return withSavepoint(jdbc, insert);
        } catch (DuplicateKeyException duplicate) {
            if (key == null || violates(duplicate, key)) {
                return 0;
            }
            throw duplicate;
        }
    }

    /**
     * Restores the transactional connection on a duplicate so the caller can inspect or
     * translate the conflict. Other SQL failures propagate normally.
     */
    private static int withSavepoint(JdbcOperations jdbc, IntSupplier insert) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            return insert.getAsInt();
        }
        return jdbc.execute((ConnectionCallback<Integer>) connection -> {
            Savepoint savepoint = connection.getAutoCommit() ? null : connection.setSavepoint();
            try {
                int count = insert.getAsInt();
                if (savepoint != null) {
                    connection.releaseSavepoint(savepoint);
                }
                return count;
            } catch (DuplicateKeyException duplicate) {
                if (savepoint != null) {
                    connection.rollback(savepoint);
                    connection.releaseSavepoint(savepoint);
                }
                throw duplicate;
            }
        });
    }

    /** Matches a declared unique index or the primary key of an inserted table. */
    public static boolean violates(DuplicateKeyException duplicate, String key) {
        for (Throwable cause = duplicate; cause != null; cause = cause.getCause()) {
            if (!(cause instanceof SQLException sql)) {
                continue;
            }
            if ("23505".equals(sql.getSQLState())
                    && sql instanceof PSQLException postgres
                    && postgres.getServerErrorMessage() != null) {
                String constraint = postgres.getServerErrorMessage().getConstraint();
                return key.equals(constraint)
                        || ("PRIMARY".equals(key) && constraint != null && constraint.endsWith("_pkey"));
            }
            if (sql.getErrorCode() == 1062) {
                // Connector/J includes the index name, optionally qualified by the table.
                String message = sql.getMessage();
                int start = message == null ? -1 : message.lastIndexOf(" for key '");
                if (start >= 0 && message.endsWith("'")) {
                    String index = message.substring(start + " for key '".length(), message.length() - 1);
                    return key.equals(index.substring(index.lastIndexOf('.') + 1));
                }
            }
        }
        return false;
    }
}
