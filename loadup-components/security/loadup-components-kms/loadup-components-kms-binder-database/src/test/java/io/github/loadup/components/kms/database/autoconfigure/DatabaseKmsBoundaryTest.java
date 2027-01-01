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
package io.github.loadup.components.kms.database.autoconfigure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.loadup.components.kms.KmsException;
import io.github.loadup.components.kms.database.DatabaseKmsKeyFiles;
import io.github.loadup.components.kms.database.DatabaseKmsSecretStore;
import io.github.loadup.components.kms.database.config.DatabaseKmsProperties;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.security.KeyStore;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class DatabaseKmsBoundaryTest {
    private final DataSource source = mock(DataSource.class);
    private final DatabaseKmsKeyFiles files = new DatabaseKmsKeyFiles(source);
    private final char[] password = "synthetic".toCharArray();

    @Test
    void rejectsInvalidIdsPasswordsAndFileHeadersBeforeDatabaseAccess() {
        for (String id : Arrays.asList(null, "../key"))
            assertThrows(IllegalArgumentException.class, () -> files.retireFile(id));
        for (char[] bad : new char[][] {null, new char[0]}) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> files.importFile("id", new ByteArrayInputStream(new byte[0]), bad, password));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> files.importFile("id", new ByteArrayInputStream(new byte[0]), password, bad));
        }
        for (byte[] bytes : List.of(new byte[0], new byte[4194305], new byte[] {1}, new byte[] {48})) {
            assertEquals(
                    KmsException.Code.INVALID_REQUEST,
                    assertThrows(
                                    KmsException.class,
                                    () -> files.importFile("id", new ByteArrayInputStream(bytes), password, password))
                            .getCode());
        }
    }

    @Test
    void refusesEmptyOrIncompatibleStores() throws Exception {
        for (String algorithm : List.of("empty", "AES", "HmacSHA256")) {
            var store = KeyStore.getInstance("PKCS12");
            store.load(null, password);
            if (!algorithm.equals("empty"))
                store.setEntry(
                        "demo",
                        new KeyStore.SecretKeyEntry(new SecretKeySpec(new byte[16], algorithm)),
                        new KeyStore.PasswordProtection(password));
            var bytes = new ByteArrayOutputStream();
            store.store(bytes, password);
            assertEquals(
                    KmsException.Code.INVALID_REQUEST,
                    assertThrows(
                                    KmsException.class,
                                    () -> files.importFile(
                                            "id", new ByteArrayInputStream(bytes.toByteArray()), password, password))
                            .getCode());
        }
    }

    @Test
    void configurationRejectsInvalidOrMissingEnvironmentBindings() {
        var config = new DatabaseKmsAutoConfiguration();
        var env = new MockEnvironment().withProperty("EMPTY", "").withProperty("STORE", "test");
        for (String name : Arrays.asList(null, "bad-name", "MISSING", "EMPTY")) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> config.databaseKmsTemplate(source, new DatabaseKmsProperties("key", name, null), env));
        }
        assertThrows(
                IllegalArgumentException.class,
                () -> config.databaseKmsTemplate(source, new DatabaseKmsProperties("key", "STORE", "UNKNOWN"), env));
    }

    @Test
    void unavailableDatabaseCannotBeMistakenForMissingSecrets() throws Exception {
        when(source.getConnection()).thenThrow(new SQLException("offline"));
        var secrets = new DatabaseKmsSecretStore(source);
        assertEquals(
                KmsException.Code.UNAVAILABLE,
                assertThrows(KmsException.class, () -> secrets.create("id", "value"))
                        .getCode());
        assertEquals(
                KmsException.Code.UNAVAILABLE,
                assertThrows(KmsException.class, () -> secrets.update("id", "value"))
                        .getCode());
        assertEquals(
                KmsException.Code.UNAVAILABLE,
                assertThrows(KmsException.class, () -> secrets.get("id")).getCode());
        assertEquals(
                KmsException.Code.UNAVAILABLE,
                assertThrows(KmsException.class, () -> files.retireFile("id")).getCode());
        assertEquals(
                KmsException.Code.UNAVAILABLE,
                assertThrows(KmsException.class, () -> files.loadTemplate("id", password, password))
                        .getCode());
    }
}
