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
package io.github.loadup.components.database.schema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class SchemaDefaultsTest {
    @Test
    void honorsPoolUrlAndIgnoresEmptyOverrides() {
        var processor = new FixedSchemaEnvironmentPostProcessor();
        var env = new MockEnvironment().withProperty("loadup.database.schema", " ");
        processor.postProcessEnvironment(env, null);
        assertNull(env.getProperty("spring.datasource.hikari.schema"));
        env.setProperty("loadup.database.schema", "orders");
        processor.postProcessEnvironment(env, null);
        assertEquals("orders", env.getProperty("spring.datasource.hikari.schema"));
        var mysql = new MockEnvironment()
                .withProperty("loadup.database.schema", "orders")
                .withProperty(
                        "spring.datasource.hikari.jdbc-url",
                        "jdbc:mysql://localhost/orders?flag&options=&currentSchema=orders")
                .withProperty("spring.datasource.hikari.connection-init-sql", " ");
        processor.postProcessEnvironment(mysql, null);
        assertEquals("TRANSACTION_READ_COMMITTED", mysql.getProperty("spring.datasource.hikari.transaction-isolation"));
    }
}
