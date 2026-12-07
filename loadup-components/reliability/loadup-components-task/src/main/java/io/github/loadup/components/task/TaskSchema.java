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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;

/** Creates and validates the task table schema. */
public final class TaskSchema {
    private TaskSchema() {}

    /** Returns the initial DDL for use by the consuming application's migration. */
    public static Resource initialScript(TaskProperties properties) {
        return initialScript(properties, JdbcDialect.POSTGRESQL);
    }

    public static Resource initialScript(TaskProperties properties, JdbcDialect dialect) {
        properties.validate();
        String path = switch (dialect) {
            case POSTGRESQL -> "db/task/pg/schema.sql";
            case MYSQL -> "db/task/mysql/schema.sql";
        };
        try {
            var resource = new ClassPathResource(path, TaskSchema.class.getClassLoader());
            String ddl = resource.getContentAsString(StandardCharsets.UTF_8);
            String script = withTablePrefix(ddl, properties.getTablePrefix());
            return new ByteArrayResource(script.getBytes(StandardCharsets.UTF_8), path);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read task schema: " + path, failure);
        }
    }

    // The bundled SQL uses loadup_task as the name stem for both tables and their indexes.
    static String withTablePrefix(String sql, String prefix) {
        return sql.replace("loadup_task", prefix + "task");
    }
}
