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

import io.github.loadup.components.database.jdbc.JdbcDialect;
import java.util.EnumMap;
import java.util.Map;

final class TaskSql {
    enum Query {
        UPSERT("""
            INSERT INTO loadup_task(id, created_at, updated_at, task_type, biz_id, payload, trace_id,
                status, next_execute_at, max_attempts)
            VALUES (?, clock_timestamp()::timestamp, clock_timestamp()::timestamp, ?, ?, ?, ?, 'PENDING',
                COALESCE(?, clock_timestamp()::timestamp), ?)
            ON CONFLICT (task_type, biz_id) DO UPDATE SET biz_id = EXCLUDED.biz_id
            """, """
                INSERT INTO loadup_task(id, created_at, updated_at, task_type, biz_id, payload, trace_id,
                    status, next_execute_at, max_attempts)
                VALUES (?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), ?, ?, ?, ?, 'PENDING',
                    COALESCE(?, CURRENT_TIMESTAMP(6)), ?)
                ON DUPLICATE KEY UPDATE id = id
                """),
        LOCK_BY_BUSINESS("SELECT * FROM loadup_task WHERE task_type = ? AND biz_id = ? FOR UPDATE"),
        EXHAUSTED_IDS("""
            SELECT id FROM loadup_task
            WHERE status = 'RUNNING' AND lease_until <= clock_timestamp()::timestamp AND attempts >= max_attempts
              AND task_type IN (:taskTypes)
            ORDER BY lease_until, id LIMIT :limit FOR UPDATE SKIP LOCKED
            """, """
                SELECT id FROM loadup_task
                WHERE status = 'RUNNING' AND lease_until <= CURRENT_TIMESTAMP(6) AND attempts >= max_attempts
                  AND CAST(task_type AS BINARY) IN (:taskTypes)
                ORDER BY lease_until, id LIMIT :limit FOR UPDATE SKIP LOCKED
                """),
        RECOVER_EXPIRED("""
            UPDATE loadup_task
            SET status = 'FAILED', claim_token = NULL, lease_until = NULL, last_error = 'LeaseExpired', updated_at = clock_timestamp()::timestamp
            WHERE id IN (:ids) AND status = 'RUNNING' AND attempts >= max_attempts
            """, """
                UPDATE loadup_task
                SET status = 'FAILED', claim_token = NULL, lease_until = NULL, last_error = 'LeaseExpired', updated_at = CURRENT_TIMESTAMP(6)
                WHERE id IN (:ids) AND status = 'RUNNING' AND attempts >= max_attempts
                """),
        CLAIM_CANDIDATE("""
            SELECT id, task_type FROM loadup_task
            WHERE task_type IN (:taskTypes) AND attempts < max_attempts
              AND ((status = 'PENDING' AND next_execute_at <= clock_timestamp()::timestamp)
                OR (status = 'RUNNING' AND lease_until <= clock_timestamp()::timestamp))
            ORDER BY next_execute_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
            """, """
                SELECT id, task_type FROM loadup_task
                WHERE CAST(task_type AS BINARY) IN (:taskTypes) AND attempts < max_attempts
                  AND ((status = 'PENDING' AND next_execute_at <= CURRENT_TIMESTAMP(6))
                    OR (status = 'RUNNING' AND lease_until <= CURRENT_TIMESTAMP(6)))
                ORDER BY next_execute_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                """),
        CLAIM("""
            UPDATE loadup_task
            SET status = 'RUNNING', attempts = attempts + 1, claim_token = ?,
                lease_until = clock_timestamp()::timestamp + CAST(? AS BIGINT) * INTERVAL '1 millisecond', updated_at = clock_timestamp()::timestamp
            WHERE id = ? RETURNING *
            """, """
                UPDATE loadup_task
                SET status = 'RUNNING', attempts = attempts + 1, claim_token = ?,
                    lease_until = TIMESTAMPADD(MICROSECOND, ? * 1000, CURRENT_TIMESTAMP(6)), updated_at = CURRENT_TIMESTAMP(6)
                WHERE id = ?
                """),
        LOCK_OWNER("""
            SELECT id FROM loadup_task
            WHERE id = ? AND status = 'RUNNING' AND claim_token = ? FOR UPDATE
            """),
        VALID_OWNER("""
            SELECT id FROM loadup_task WHERE id = ? AND claim_token = ? AND status = 'RUNNING'
                AND lease_until > clock_timestamp()::timestamp FOR UPDATE
            """, """
                SELECT id FROM loadup_task WHERE id = ? AND claim_token = ? AND status = 'RUNNING'
                    AND lease_until > CURRENT_TIMESTAMP(6) FOR UPDATE
                """),
        COMPLETE("""
            DELETE FROM loadup_task
            WHERE id = ? AND status = 'RUNNING' AND claim_token = ? AND lease_until > clock_timestamp()::timestamp
            """, """
                DELETE FROM loadup_task
                WHERE id = ? AND status = 'RUNNING' AND claim_token = ? AND lease_until > CURRENT_TIMESTAMP(6)
                """),
        FAIL("""
            UPDATE loadup_task
            SET status = ?, claim_token = NULL, lease_until = NULL, last_error = ?,
                next_execute_at = COALESCE(clock_timestamp()::timestamp + CAST(? AS BIGINT) * INTERVAL '1 millisecond', next_execute_at), updated_at = clock_timestamp()::timestamp
            WHERE id = ? AND status = 'RUNNING' AND claim_token = ? AND lease_until > clock_timestamp()::timestamp
            """, """
                UPDATE loadup_task
                SET status = ?, claim_token = NULL, lease_until = NULL, last_error = ?,
                    next_execute_at = COALESCE(TIMESTAMPADD(MICROSECOND, ? * 1000, CURRENT_TIMESTAMP(6)), next_execute_at), updated_at = CURRENT_TIMESTAMP(6)
                WHERE id = ? AND status = 'RUNNING' AND claim_token = ? AND lease_until > CURRENT_TIMESTAMP(6)
                """),
        FIND_BY_ID("SELECT * FROM loadup_task WHERE id = ?"),
        FIND_BY_BUSINESS("SELECT * FROM loadup_task WHERE task_type = ? AND biz_id = ?"),
        FIND_FAILURES("SELECT * FROM loadup_task WHERE status = 'FAILED' ORDER BY created_at, id LIMIT ?"),
        CANCEL("""
            UPDATE loadup_task
            SET status = 'CANCELLED', claim_token = NULL, lease_until = NULL, updated_at = clock_timestamp()::timestamp
            WHERE id = ? AND status IN ('PENDING', 'RUNNING', 'FAILED')
            """, """
                UPDATE loadup_task
                SET status = 'CANCELLED', claim_token = NULL, lease_until = NULL, updated_at = CURRENT_TIMESTAMP(6)
                WHERE id = ? AND status IN ('PENDING', 'RUNNING', 'FAILED')
                """),
        RESCHEDULE("""
            UPDATE loadup_task
            SET status = 'PENDING', next_execute_at = ?, attempts = 0,
                claim_token = NULL, lease_until = NULL, last_error = NULL, updated_at = clock_timestamp()::timestamp
            WHERE id = ? AND status IN ('PENDING', 'FAILED', 'CANCELLED')
            """, """
                UPDATE loadup_task
                SET status = 'PENDING', next_execute_at = ?, attempts = 0,
                    claim_token = NULL, lease_until = NULL, last_error = NULL, updated_at = CURRENT_TIMESTAMP(6)
                WHERE id = ? AND status IN ('PENDING', 'FAILED', 'CANCELLED')
                """),
        RETRY_FAILED("""
            UPDATE loadup_task
            SET status = 'PENDING', next_execute_at = clock_timestamp()::timestamp, attempts = 0,
                claim_token = NULL, lease_until = NULL, last_error = NULL, updated_at = clock_timestamp()::timestamp
            WHERE id = ? AND status = 'FAILED'
            """, """
                UPDATE loadup_task
                SET status = 'PENDING', next_execute_at = CURRENT_TIMESTAMP(6), attempts = 0,
                    claim_token = NULL, lease_until = NULL, last_error = NULL, updated_at = CURRENT_TIMESTAMP(6)
                WHERE id = ? AND status = 'FAILED'
                """),
        INSERT_OPERATION("""
            INSERT INTO loadup_task_operation(id, created_at, updated_at, task_id, operator_id, reason)
            VALUES (?, clock_timestamp()::timestamp, clock_timestamp()::timestamp, ?, ?, ?)
            """, """
                INSERT INTO loadup_task_operation(id, created_at, updated_at, task_id, operator_id, reason)
                VALUES (?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), ?, ?, ?)
                """),
        COUNT_PENDING("SELECT COUNT(*) FROM loadup_task WHERE status IN ('PENDING', 'RUNNING')"),
        COUNT_PENDING_TYPE(
                "SELECT COUNT(*) FROM loadup_task WHERE status IN ('PENDING', 'RUNNING') AND task_type = :taskType"),
        COUNT_FAILED("SELECT COUNT(*) FROM loadup_task WHERE status = 'FAILED'"),
        COUNT_FAILED_TYPE("SELECT COUNT(*) FROM loadup_task WHERE status = 'FAILED' AND task_type = :taskType"),
        OLDEST_PENDING("""
            SELECT COALESCE(CAST(EXTRACT(EPOCH FROM (clock_timestamp()::timestamp - MIN(created_at))) AS BIGINT), 0) FROM loadup_task WHERE status IN ('PENDING', 'RUNNING')
            """, """
                SELECT COALESCE(TIMESTAMPDIFF(SECOND, MIN(created_at), CURRENT_TIMESTAMP(6)), 0) FROM loadup_task WHERE status IN ('PENDING', 'RUNNING')
                """),
        OLDEST_PENDING_TYPE("""
            SELECT COALESCE(CAST(EXTRACT(EPOCH FROM (clock_timestamp()::timestamp - MIN(created_at))) AS BIGINT), 0) FROM loadup_task WHERE status IN ('PENDING', 'RUNNING') AND task_type = :taskType
            """, """
                SELECT COALESCE(TIMESTAMPDIFF(SECOND, MIN(created_at), CURRENT_TIMESTAMP(6)), 0) FROM loadup_task WHERE status IN ('PENDING', 'RUNNING') AND task_type = :taskType
                """);

        private final String postgres;
        private final String mysql;

        Query(String sql) {
            this(sql, sql);
        }

        Query(String postgres, String mysql) {
            this.postgres = postgres;
            this.mysql = mysql;
        }

        String template(JdbcDialect dbType) {
            return switch (dbType) {
                case POSTGRESQL -> postgres;
                case MYSQL -> mysql;
            };
        }
    }

    private final Map<Query, String> statements = new EnumMap<>(Query.class);

    TaskSql(TaskProperties properties, JdbcDialect dialect) {
        for (Query query : Query.values()) {
            String template = query.template(dialect).strip();
            statements.put(query, TaskSchema.withTablePrefix(template, properties.getTablePrefix()));
        }
    }

    String get(Query query) {
        return statements.get(query);
    }
}
