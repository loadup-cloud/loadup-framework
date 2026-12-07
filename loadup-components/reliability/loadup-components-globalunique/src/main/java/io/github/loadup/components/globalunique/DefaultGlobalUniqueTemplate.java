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

import io.github.loadup.commons.log.LogUtil;
import io.github.loadup.components.database.id.IdGenerator;
import io.github.loadup.components.database.jdbc.JdbcDialect;
import io.github.loadup.components.globalunique.model.GlobalUniqueClaim;
import io.github.loadup.components.globalunique.model.GlobalUniqueRecord;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Default global uniqueness template. */
public class DefaultGlobalUniqueTemplate implements GlobalUniqueTemplate {

    private final JdbcTemplate jdbc;
    private final IdGenerator idGenerator;
    private final Clock clock;
    private final GlobalUniqueSql sql;

    public DefaultGlobalUniqueTemplate(
            JdbcTemplate jdbc, IdGenerator idGenerator, Clock clock, GlobalUniqueProperties properties) {
        this(jdbc, idGenerator, clock, properties, JdbcDialect.detect(jdbc));
    }

    DefaultGlobalUniqueTemplate(
            JdbcTemplate jdbc,
            IdGenerator idGenerator,
            Clock clock,
            GlobalUniqueProperties properties,
            JdbcDialect dialect) {
        this.jdbc = jdbc;
        this.idGenerator = idGenerator;
        this.clock = clock;
        this.sql = GlobalUniqueSql.from(properties, dialect);
    }

    @Override
    public boolean claim(String bizType, String uniqueKey) {
        return claim(new GlobalUniqueClaim(bizType, uniqueKey, null, null));
    }

    @Override
    public boolean claim(GlobalUniqueClaim claim) {
        Objects.requireNonNull(claim, "claim must not be null");
        LocalDateTime now = LocalDateTime.now(clock);
        String id = idGenerator.generate();
        int inserted;
        try {
            inserted = jdbc.update(
                    sql.insert(), id, claim.bizType(), claim.uniqueKey(), claim.bizId(), claim.requestData(), now, now);
        } catch (DuplicateKeyException failure) {
            if (sql.dbType() != JdbcDialect.MYSQL
                    || find(sql.findConflict(), claim.bizType(), claim.uniqueKey())
                            .isEmpty()) {
                throw failure;
            }
            return duplicateClaim(claim);
        }
        if (inserted == 0) {
            if (find(claim.bizType(), claim.uniqueKey()).isEmpty()) {
                throw new DataIntegrityViolationException("Global unique key exists but is not active");
            }
            return duplicateClaim(claim);
        }
        if (inserted != 1) {
            throw new IllegalStateException("Unexpected global unique insert count: " + inserted);
        }
        return true;
    }

    private boolean duplicateClaim(GlobalUniqueClaim claim) {
        LogUtil.debug(
                DefaultGlobalUniqueTemplate.class,
                "Global unique claim already exists: bizType={}, uniqueKey={}",
                claim.bizType(),
                claim.uniqueKey());
        return false;
    }

    @Override
    public Optional<GlobalUniqueRecord> find(String bizType, String uniqueKey) {
        return find(sql.find(), bizType, uniqueKey);
    }

    private Optional<GlobalUniqueRecord> find(String statement, String bizType, String uniqueKey) {
        return jdbc
                .query(
                        statement,
                        (rs, row) -> new GlobalUniqueRecord(
                                rs.getString("id"),
                                rs.getString("biz_type"),
                                rs.getString("unique_key"),
                                rs.getString("biz_id"),
                                rs.getString("request_data"),
                                rs.getObject("created_at", LocalDateTime.class),
                                rs.getObject("updated_at", LocalDateTime.class)),
                        bizType,
                        uniqueKey)
                .stream()
                .findFirst();
    }
}
