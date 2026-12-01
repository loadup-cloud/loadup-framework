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
package io.github.loadup.components.globalunique;

import io.github.loadup.components.database.jdbc.JdbcDialect;

record GlobalUniqueSql(JdbcDialect dbType, String insert, String find, String findConflict) {
    private static final String INSERT = """
            INSERT INTO loadup_global_unique
                (id, biz_type, unique_key, biz_id, request_data, created_at, updated_at, deleted)
            VALUES (?, ?, ?, ?, ?, ?, ?, FALSE)
            """;
    private static final String FIND = """
            SELECT id, biz_type, unique_key, biz_id, request_data, created_at, updated_at
            FROM loadup_global_unique
            WHERE biz_type = ? AND unique_key = ? AND deleted = FALSE
            """;

    static GlobalUniqueSql from(GlobalUniqueProperties properties, JdbcDialect dbType) {
        properties.validate();
        String prefix = properties.getTablePrefix();
        String insert = GlobalUniqueSchema.withTablePrefix(INSERT, prefix);
        String find = GlobalUniqueSchema.withTablePrefix(FIND, prefix);
        return switch (dbType) {
            case POSTGRESQL ->
                new GlobalUniqueSql(dbType, insert + "ON CONFLICT (biz_type, unique_key) DO NOTHING", find, find);
            case MYSQL -> new GlobalUniqueSql(dbType, insert, find, find + "FOR SHARE");
        };
    }
}
