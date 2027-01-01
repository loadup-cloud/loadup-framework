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
package io.github.loadup.components.kms.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.loadup.components.kms.KmsCiphertext;
import io.github.loadup.components.kms.KmsException;
import io.github.loadup.components.kms.KmsKeyMetadata;
import io.github.loadup.components.kms.KmsTemplate;
import io.github.loadup.components.kms.keystore.KeyStoreKmsSecretManager;
import io.github.loadup.components.kms.keystore.KeyStoreKmsTemplate;
import java.math.BigInteger;
import java.security.Key;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.interfaces.RSAPrivateKey;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class KeyStoreBoundaryTest {
    private final KmsTemplate kms = mock(KmsTemplate.class);
    private final KeyStoreKmsSecretManager.Storage storage = mock(KeyStoreKmsSecretManager.Storage.class);

    @Test
    void requiresBothCapabilities() {
        for (String alias : Arrays.asList(null, " "))
            assertThrows(IllegalArgumentException.class, () -> new KeyStoreKmsSecretManager(kms, alias, storage));
        for (boolean encrypt : List.of(true, false)) {
            when(kms.metadata("key"))
                    .thenReturn(new KmsKeyMetadata("key", "AES", 1, 1, 1, encrypt, !encrypt, false, Map.of()));
            assertThrows(IllegalArgumentException.class, () -> new KeyStoreKmsSecretManager(kms, "key", storage));
        }
    }

    @Test
    void rejectsInvalidStorageAndProviderResponses() {
        when(kms.metadata("key")).thenReturn(new KmsKeyMetadata("key", "AES", 1, 1, 1, true, true, false, Map.of()));
        var manager = new KeyStoreKmsSecretManager(kms, "key", storage);
        var oversized = "local:v1:" + "A".repeat(42000);
        for (String stored : List.of("bad", oversized, "local:v1:!")) {
            when(storage.get(any())).thenReturn(Optional.of(stored));
            assertEquals(
                    KmsException.Code.INVALID_RESPONSE,
                    assertThrows(KmsException.class, () -> manager.get("demo")).getCode());
        }
        when(storage.get(any())).thenReturn(Optional.of("local:v1:AAAA"));
        when(kms.decrypt(any(), any())).thenReturn(new byte[0], new byte[128]);
        for (int i = 0; i < 2; i++)
            assertEquals(
                    KmsException.Code.INVALID_RESPONSE,
                    assertThrows(KmsException.class, () -> manager.get("demo")).getCode());
        for (var cipher : List.of(
                new KmsCiphertext("other", 1, "local:v1:AAAA"),
                new KmsCiphertext("key", 1, "vault:v1:AAAA"),
                new KmsCiphertext("key", 1, oversized))) {
            when(kms.encrypt(any(), any())).thenReturn(cipher);
            assertEquals(
                    KmsException.Code.INVALID_RESPONSE,
                    assertThrows(KmsException.class, () -> manager.create("demo", "test"))
                            .getCode());
        }
    }

    @Test
    void skipsNonRsaCertificatesAndHistoryKeyEntries() throws Exception {
        var store = mock(KeyStore.class);
        var cert = mock(Certificate.class);
        when(store.getCertificate(any())).thenReturn(cert);
        when(store.aliases())
                .thenReturn(Collections.enumeration(List.of("other.history.1", "demo.history.1", "demo.history.2")));
        when(store.isCertificateEntry("demo.history.2")).thenReturn(true);
        var template = new KeyStoreKmsTemplate(store, new char[] {'x'});
        assertEquals(List.of(), template.verificationKeys("demo"));
    }

    @Test
    void checksSupportedKeyTypesAndSizes() {
        var rsa = mock(RSAPrivateKey.class);
        for (int bits : List.of(1024, 2048, 3072, 4096)) {
            when(rsa.getModulus()).thenReturn(BigInteger.ONE.shiftLeft(bits - 1));
            assertEquals(bits != 1024, supported(rsa));
        }
        var secret = mock(SecretKey.class);
        when(secret.getAlgorithm()).thenReturn("AES");
        assertEquals(false, supported(secret));
        assertEquals(false, supported(mock(Key.class)));
    }

    private boolean supported(Key key) {
        return ReflectionTestUtils.invokeMethod(DatabaseKmsKeyFiles.class, "supported", key);
    }
}
