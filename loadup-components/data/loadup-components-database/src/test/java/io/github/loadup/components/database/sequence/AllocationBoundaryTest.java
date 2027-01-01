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
package io.github.loadup.components.database.sequence;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.loadup.commons.error.CommonException;
import io.github.loadup.components.database.id.SnowflakeIdGenerator;
import io.github.loadup.components.database.jdbc.JdbcDialect;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.time.Clock;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class AllocationBoundaryTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SequenceScope scope = new SequenceScope("item", null, 10);

    private DatabaseSequenceRangeAllocator allocator() {
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(i -> new SimpleTransactionStatus());
        doReturn(JdbcDialect.POSTGRESQL).when(jdbc).execute(ArgumentMatchers.<ConnectionCallback<JdbcDialect>>any());
        return new DatabaseSequenceRangeAllocator(jdbc, manager, Clock.systemUTC(), new SequenceProperties());
    }

    @Test
    void rejectsInvalidInputsAndMissingRows() {
        var allocator = allocator();
        assertThrows(CommonException.class, () -> allocator.reserve(null, 1));
        assertThrows(CommonException.class, () -> allocator.reserve(scope, 0));
        assertThrows(CommonException.class, () -> allocator.reserve(scope, 1));
        verify(jdbc, times(1)).update(anyString(), any(Object[].class));
    }

    @Test
    void rejectsInvalidRowsAndLostUpdates() throws Exception {
        var allocator = allocator();
        var rs = mock(ResultSet.class);
        when(rs.getLong("max_allocated")).thenReturn(-1L, 11L, 0L);
        when(rs.getLong("max_value")).thenReturn(10L);
        doAnswer(i -> i.<RowMapper<?>>getArgument(1).mapRow(rs, 0))
                .when(jdbc)
                .queryForObject(anyString(), any(RowMapper.class), eq(scope.key()));
        for (int i = 0; i < 3; i++) assertThrows(CommonException.class, () -> allocator.reserve(scope, 1));
        verify(jdbc, times(4)).update(anyString(), any(Object[].class));
    }

    @Test
    void boundsRetriesAndHonorsInterrupts() {
        var allocator = allocator();
        var conflict = new TransientDataAccessResourceException("busy");
        when(jdbc.update(anyString(), any(Object[].class))).thenThrow(conflict);
        assertSame(
                conflict,
                assertThrows(CommonException.class, () -> allocator.reserve(scope, 1))
                        .getCause());
        verify(jdbc, times(8)).update(anyString(), any(Object[].class));
        Thread.currentThread().interrupt();
        try {
            assertThrows(CommonException.class, () -> allocator.reserve(scope, 1));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        verify(jdbc, times(9)).update(anyString(), any(Object[].class));
        var permanent = new DataIntegrityViolationException("bad");
        doThrow(permanent).when(jdbc).update(anyString(), any(Object[].class));
        assertSame(
                permanent,
                assertThrows(CommonException.class, () -> allocator.reserve(scope, 1))
                        .getCause());
    }

    @Test
    void validatesDatabaseAndNodeSettings() throws Exception {
        var conn = mock(Connection.class);
        var meta = mock(DatabaseMetaData.class);
        when(conn.getMetaData()).thenReturn(meta);
        when(meta.getDatabaseProductName()).thenReturn("unsupported");
        when(jdbc.execute(ArgumentMatchers.<ConnectionCallback<JdbcDialect>>any()))
                .thenAnswer(
                        i -> i.<ConnectionCallback<JdbcDialect>>getArgument(0).doInConnection(conn));
        assertThrows(IllegalArgumentException.class, () -> JdbcDialect.detect(jdbc));
        var properties = new SequenceProperties();
        assertThrows(IllegalArgumentException.class, () -> SequenceSchema.initialScript(conn, properties));
        for (String prefix : Arrays.asList(null, "INVALID")) {
            properties.setTablePrefix(prefix);
            assertThrows(IllegalArgumentException.class, properties::validate);
        }
        for (int id : new int[] {-1, 32}) {
            assertThrows(IllegalArgumentException.class, () -> new SnowflakeIdGenerator(id, 0));
            assertThrows(IllegalArgumentException.class, () -> new SnowflakeIdGenerator(0, id));
        }
    }
}
