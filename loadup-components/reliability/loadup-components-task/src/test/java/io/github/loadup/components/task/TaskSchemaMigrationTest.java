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

import static org.assertj.core.api.Assertions.assertThat;

import io.github.loadup.components.database.jdbc.JdbcDialect;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class TaskSchemaMigrationTest {

    @Test
    void postgresMigrationMatchesSchemaTemplate() throws IOException {
        assertThat(ddl("db/migration/framework/postgresql/task/V20260101000001__create_task.sql"))
                .isEqualTo(ddlWithPrefix("db/task/pg/schema.sql"));
    }

    @Test
    void mysqlMigrationMatchesSchemaTemplate() throws IOException {
        assertThat(ddl("db/migration/framework/mysql/task/V20260101000001__create_task.sql"))
                .isEqualTo(ddlWithPrefix("db/task/mysql/schema.sql"));
    }

    @Test
    void initialScriptsRenderTheBundledDialectTemplate() throws IOException {
        var properties = new TaskProperties();
        var postgres = TaskSchema.initialScript(properties);
        var mysql = TaskSchema.initialScript(properties, JdbcDialect.MYSQL);
        assertThat(postgres.getContentAsString(StandardCharsets.UTF_8)).contains("loadup_task");
        assertThat(mysql.getContentAsString(StandardCharsets.UTF_8))
                .contains("loadup_task")
                .contains("ENGINE=InnoDB");
    }

    private static String ddlWithPrefix(String path) throws IOException {
        return ddl(path).replace("loadup_task", "${taskTablePrefix}task");
    }

    private static String ddl(String path) throws IOException {
        try (InputStream input = TaskSchemaMigrationTest.class.getClassLoader().getResourceAsStream(path)) {
            if (input == null) {
                throw new IOException("Missing resource: " + path);
            }
            String sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            return Arrays.stream(sql.split("\\R"))
                    .map(String::stripTrailing)
                    .filter(line -> !line.startsWith("--"))
                    .collect(Collectors.joining("\n"))
                    .strip();
        }
    }
}
