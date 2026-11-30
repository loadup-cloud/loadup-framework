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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.loadup.components.globalunique.model.GlobalUniqueClaim;
import io.github.loadup.components.globalunique.model.GlobalUniqueRecord;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class GlobalUniqueContractTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final DefaultGlobalUniqueTemplate template =
            new DefaultGlobalUniqueTemplate(jdbc, () -> "id", Clock.systemUTC());

    @Test
    void insertedClaimWinsAndKnownDuplicateReturnsFalse() {
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);
        assertThat(template.claim("order", "1")).isTrue();

        doReturn(0).when(jdbc).update(anyString(), any(), any(), any(), any(), any(), any(), any());
        var stored = new GlobalUniqueRecord("id", "order", "key", null, null, null, null);
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<GlobalUniqueRecord>>any(), any(), any()))
                .thenReturn(List.of(stored));
        assertThat(template.claim("order", "key")).isFalse();
    }

    @Test
    void onlyDuplicateBusinessClaimsAreConvertedToFalse() {
        var failure = new DuplicateKeyException("synthetic duplicate");
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(failure);
        assertThatThrownBy(() -> template.claim("order", "key")).isSameAs(failure);
        doReturn(0).when(jdbc).update(anyString(), any(), any(), any(), any(), any(), any(), any());
        assertThatThrownBy(() -> template.claim("order", "key")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> template.claim((GlobalUniqueClaim) null)).isInstanceOf(NullPointerException.class);
        assertThat(template.find("order", "missing")).isEmpty();
    }

    @Test
    void rejectsAnUnexpectedInsertCount() {
        when(jdbc.update(anyString(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(2);
        assertThatThrownBy(() -> template.claim("order", "key"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Unexpected global unique insert count: 2");
    }

    @Test
    void rejectsMissingDialectAndInvalidTablePrefixes() {
        var properties = new GlobalUniqueProperties();
        properties.setDbType(null);
        assertThatThrownBy(() -> GlobalUniqueSchema.initialScript(properties))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid GlobalUnique database type or table prefix");

        properties.setDbType(GlobalUniqueProperties.DbType.PG);
        for (String prefix : new String[] {null, "Ops_", "ops-", "a".repeat(36)}) {
            properties.setTablePrefix(prefix);
            assertThatThrownBy(() -> GlobalUniqueSchema.initialScript(properties))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Invalid GlobalUnique database type or table prefix");
        }
    }

    @Test
    void acceptsAnEmptyPrefixAndTheLongestSupportedPostgresPrefix() throws Exception {
        var properties = new GlobalUniqueProperties();
        for (String prefix : List.of("", "a".repeat(35))) {
            properties.setTablePrefix(prefix);
            String ddl = GlobalUniqueSchema.initialScript(properties).getContentAsString(StandardCharsets.UTF_8);
            assertThat(ddl)
                    .contains("CREATE TABLE IF NOT EXISTS " + prefix + "global_unique")
                    .contains("idx_" + prefix + "global_unique_created_at")
                    .doesNotContain("loadup_global_unique");
        }
    }

    @Test
    void claimsNormalizeRequiredFieldsAndEnforceLengthBoundaries() {
        var claim = new GlobalUniqueClaim(" order ", " key ", "b".repeat(100), "diagnostic");
        assertThat(claim.bizType()).isEqualTo("order");
        assertThat(claim.uniqueKey()).isEqualTo("key");
        assertThat(new GlobalUniqueClaim("b".repeat(64), "k".repeat(255), null, null).uniqueKey())
                .hasSize(255);
        for (String invalid : new String[] {null, " ", "b".repeat(65)}) {
            assertThatThrownBy(() -> new GlobalUniqueClaim(invalid, "key", null, null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (String invalid : new String[] {null, " ", "k".repeat(256)}) {
            assertThatThrownBy(() -> new GlobalUniqueClaim("order", invalid, null, null))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new GlobalUniqueClaim("order", "key", "b".repeat(101), null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
