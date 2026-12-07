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
package io.github.loadup.components.testcontainers.database;

import io.github.loadup.components.testcontainers.annotation.ContainerType;
import io.github.loadup.components.testcontainers.annotation.EnableTestContainers;

@EnableTestContainers(ContainerType.POSTGRESQL)
/** Base test class backed by a shared PostgreSQL container. */
public abstract class AbstractPostgreSQLContainerTest {

    protected String getJdbcUrl() {
        return SharedPostgreSQLContainer.getJdbcUrl();
    }

    protected String getUsername() {
        return SharedPostgreSQLContainer.getUsername();
    }

    protected String getPassword() {
        return SharedPostgreSQLContainer.getPassword();
    }

    protected String getDatabaseName() {
        return SharedPostgreSQLContainer.getDatabaseName();
    }

    protected String getHost() {
        return SharedPostgreSQLContainer.getHost();
    }

    protected Integer getMappedPort() {
        return SharedPostgreSQLContainer.getMappedPort();
    }
}
