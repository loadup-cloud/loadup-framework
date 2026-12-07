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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;

/** Creates and validates the global uniqueness schema. */
public final class GlobalUniqueSchema {
    private GlobalUniqueSchema() {}

    /** Returns the initial DDL for use by the consuming application's migration. */
    public static Resource initialScript(GlobalUniqueProperties properties) {
        return initialScript(properties, JdbcDialect.POSTGRESQL);
    }

    public static Resource initialScript(GlobalUniqueProperties properties, JdbcDialect dialect) {
        properties.validate();
        String path = switch (dialect) {
            case POSTGRESQL -> "db/schema/global_unique.sql";
            case MYSQL -> "db/globalunique/mysql/schema.sql";
        };
        try {
            var resource = new ClassPathResource(path, GlobalUniqueSchema.class.getClassLoader());
            String ddl = resource.getContentAsString(StandardCharsets.UTF_8);
            String script = withTablePrefix(ddl, properties.getTablePrefix());
            return new ByteArrayResource(script.getBytes(StandardCharsets.UTF_8), path);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read GlobalUnique schema: " + path, failure);
        }
    }

    static String withTablePrefix(String sql, String prefix) {
        return sql.replace("loadup_global_unique", prefix + "global_unique");
    }
}
