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
package io.github.loadup.components.database.sequence;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;

/** Creates and validates the sequence schema. */
public final class SequenceSchema {
    private SequenceSchema() {}

    /** Returns the initial DDL for use by the consuming application's migration. */
    public static Resource initialScript(Connection connection, SequenceProperties properties) throws SQLException {
        properties.validate();
        String databaseProduct = connection.getMetaData().getDatabaseProductName();
        String path = switch (databaseProduct) {
            case "PostgreSQL" -> "db/sequence/pg/schema.sql";
            case "MySQL" -> "db/sequence/mysql/schema.sql";
            default ->
                throw new IllegalArgumentException("Unsupported database for sequence allocation: " + databaseProduct);
        };
        try {
            var resource = new ClassPathResource(path, SequenceSchema.class.getClassLoader());
            String ddl = resource.getContentAsString(StandardCharsets.UTF_8);
            // The bundled scripts share this stem across the table, index, and constraints.
            String script = ddl.replace("loadup_sequence_", properties.getTablePrefix() + "sequence_");
            return new ByteArrayResource(script.getBytes(StandardCharsets.UTF_8), path);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot read sequence schema: " + path, failure);
        }
    }
}
