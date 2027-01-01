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
package io.github.loadup.components.database.jdbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.postgresql.util.PSQLException;
import org.postgresql.util.PSQLState;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class JdbcInsertBoundaryTest {
    private final JdbcOperations jdbc = mock(JdbcOperations.class);

    private DuplicateKeyException duplicate(SQLException sql) {
        return new DuplicateKeyException("duplicate", sql);
    }

    private boolean matches(String name, String key) {
        return JdbcInsert.violates(
                duplicate(new PSQLException(
                        new ServerErrorMessage("SERROR\0C23505\0" + (name == null ? "" : "n" + name + "\0") + "\0"))),
                key);
    }

    @Test
    void postgresRequiresServerConstraint() {
        assertTrue(matches("orders_pkey", "PRIMARY"));
        assertTrue(matches("ux", "ux"));
        assertFalse(matches("ux", "PRIMARY"));
        assertFalse(matches(null, "PRIMARY"));
        assertFalse(matches("ux", "other"));
        assertFalse(JdbcInsert.violates(duplicate(new PSQLException("duplicate", PSQLState.UNIQUE_VIOLATION)), "ux"));
        assertFalse(JdbcInsert.violates(duplicate(new SQLException("duplicate", "23505")), "ux"));
    }

    @Test
    void mysqlMatchesQualifiedKeyOnly() {
        var conflict = duplicate(new SQLException("Duplicate entry 'x' for key 'orders.ux'", "23000", 1062));
        assertEquals(0, JdbcInsert.ifAbsent(jdbc, "ux", () -> {
            throw conflict;
        }));
        assertSame(
                conflict,
                assertThrows(
                        DuplicateKeyException.class,
                        () -> JdbcInsert.ifAbsent(jdbc, "other", () -> {
                            throw conflict;
                        })));
        for (String message : Arrays.asList(null, "bad", "bad for key 'ux"))
            assertFalse(JdbcInsert.violates(duplicate(new SQLException(message, "23000", 1062)), "ux"));
    }

    @Test
    void forwardsBothKindsOfParameters() {
        var named = mock(NamedParameterJdbcTemplate.class);
        when(named.getJdbcOperations()).thenReturn(jdbc);
        var args = new MapSqlParameterSource("id", 1);
        when(named.update("sql", args)).thenReturn(1);
        when(jdbc.update("sql", 1)).thenReturn(1);
        assertEquals(1, JdbcInsert.ifAbsent(named, null, "sql", args));
        assertEquals(1, JdbcInsert.ifAbsent(jdbc, null, "sql", 1));
    }

    @Test
    void onlyRollsBackTransactionalDuplicates() throws Exception {
        var conn = mock(Connection.class);
        var point = mock(Savepoint.class);
        when(conn.setSavepoint()).thenReturn(point);
        when(jdbc.execute(ArgumentMatchers.<ConnectionCallback<Integer>>any()))
                .thenAnswer(i -> i.<ConnectionCallback<Integer>>getArgument(0).doInConnection(conn));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            for (boolean auto : new boolean[] {true, false}) {
                when(conn.getAutoCommit()).thenReturn(auto);
                assertEquals(1, JdbcInsert.ifAbsent(jdbc, null, () -> 1));
                assertEquals(0, JdbcInsert.ifAbsent(jdbc, null, () -> {
                    throw new DuplicateKeyException("duplicate");
                }));
            }
            verify(conn).rollback(point);
            verify(conn, times(2)).releaseSavepoint(point);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
