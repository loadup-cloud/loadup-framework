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
package io.github.loadup.components.globalunique;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "loadup.global-unique")
public class GlobalUniqueProperties {
    public enum DbType {
        PG,
        MYSQL
    }

    private boolean enabled = true;
    private DbType dbType = DbType.PG;
    private String tablePrefix = "loadup_";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public DbType getDbType() {
        return dbType;
    }

    public void setDbType(DbType dbType) {
        this.dbType = dbType;
    }

    public String getTablePrefix() {
        return tablePrefix;
    }

    public void setTablePrefix(String tablePrefix) {
        this.tablePrefix = tablePrefix;
    }

    void validate() {
        // Leave room for idx_global_unique_created_at in PostgreSQL's 63-byte identifier limit.
        if (dbType == null || tablePrefix == null || !tablePrefix.matches("(?:[a-z][a-z0-9_]{0,34})?")) {
            throw new IllegalArgumentException("Invalid GlobalUnique database type or table prefix");
        }
    }
}
