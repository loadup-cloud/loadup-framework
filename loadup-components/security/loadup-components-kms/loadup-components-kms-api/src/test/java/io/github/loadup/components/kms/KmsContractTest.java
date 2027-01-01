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
package io.github.loadup.components.kms;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class KmsContractTest {
    @Test
    void keepsNativeAndLegacyKeyReferencesPinnedToTheirOriginalVersion() {
        var nativeVersion = new KmsProviderVersion("master-id", "version-4");
        var nativeCiphertext = new KmsCiphertext("payments", 0, "aliyun:AQID", nativeVersion);
        var legacyCiphertext = new KmsCiphertext("payments", 4, "aliyun:v4:AQID");
        assertEquals(new KmsKeyRef("payments", 0, nativeVersion), nativeCiphertext.keyRef());
        assertEquals(new KmsKeyRef("payments", 4), legacyCiphertext.keyRef());
        assertEquals(new KmsKeyRef("payments", 0), KmsKeyRef.latest("payments"));

        assertThrows(IllegalArgumentException.class, () -> new KmsKeyRef("payments", 4, nativeVersion));
        assertThrows(IllegalArgumentException.class, () -> new KmsCiphertext("payments", 3, "vault:v4:AQID"));
        assertThrows(IllegalArgumentException.class, () -> new KmsCiphertext("payments", 0, "aliyun:AQID"));
        assertThrows(IllegalArgumentException.class, () -> new KmsProviderVersion("alias/payments", "version-4"));
        assertFalse(nativeCiphertext.toString().contains("AQID"));
    }

    @Test
    void signatureDoesNotShareItsByteArrayOrExposeItInDiagnostics() {
        var algorithm = KmsSignatureAlgorithm.RSA_SHA256_PSS;
        byte[] source = {1, 2, 3};
        var signature = new KmsSignature("payments", 1, algorithm, source);
        source[0] = 0;
        signature.bytes()[1] = 0;

        assertArrayEquals(new byte[] {1, 2, 3}, signature.bytes());
        assertEquals("AQID", signature.base64());
        assertEquals(new KmsKeyRef("payments", 1), signature.keyRef());
        assertFalse(signature.toString().contains(signature.base64()));
        assertThrows(IllegalArgumentException.class, () -> new KmsSignature("payments", 0, algorithm, source));
        assertThrows(IllegalArgumentException.class, () -> new KmsSignature("payments", 1, algorithm, new byte[513]));
    }

    @Test
    void validatesSecretNamesAndMeasuresValuesInUtf8Bytes() {
        KmsSecretManager.validateName("a".repeat(128));
        assertThrows(IllegalArgumentException.class, () -> KmsSecretManager.validateName("a".repeat(129)));
        assertThrows(IllegalArgumentException.class, () -> KmsSecretManager.validateName("../payments"));

        String maxUtf8Value = "界".repeat(10_240);
        KmsSecretManager.validateValue(maxUtf8Value);
        assertThrows(IllegalArgumentException.class, () -> KmsSecretManager.validateValue(maxUtf8Value + "x"));
        assertThrows(IllegalArgumentException.class, () -> KmsSecretManager.validateValue(""));
        assertThrows(
                IllegalArgumentException.class,
                () -> KmsSecretManager.validateValue(Character.toString((char) 0xD800)));
    }

    @Test
    void rejectsIncompleteOrConflictingReferences() {
        var provider = new KmsProviderVersion("id", "v1");
        var algorithm = KmsSignatureAlgorithm.RSA_SHA256_PKCS1;
        assertThrows(IllegalArgumentException.class, () -> new KmsKeyRef(null));
        assertThrows(IllegalArgumentException.class, () -> new KmsKeyRef("a/b"));
        assertThrows(IllegalArgumentException.class, () -> new KmsKeyRef("key", -1));
        assertThrows(IllegalArgumentException.class, () -> new KmsProviderVersion(null, "v1"));
        assertThrows(IllegalArgumentException.class, () -> new KmsProviderVersion("id", ""));
        assertThrows(IllegalArgumentException.class, () -> new KmsCiphertext("key", 1, null));
        assertThrows(IllegalArgumentException.class, () -> new KmsCiphertext("key", 1, "aliyun:AQID", provider));
        assertThrows(IllegalArgumentException.class, () -> new KmsCiphertext("key", 0, null, provider));
        assertThrows(IllegalArgumentException.class, () -> new KmsCiphertext("key", 0, "invalid", provider));
        assertThrows(IllegalArgumentException.class, () -> new KmsSignature("key", 1, null, new byte[] {1}));
        assertThrows(IllegalArgumentException.class, () -> new KmsSignature("key", 1, algorithm, null));
        assertThrows(IllegalArgumentException.class, () -> new KmsSignature("key", 1, algorithm, new byte[0]));
        assertThrows(
                IllegalArgumentException.class, () -> new KmsSignature("key", 1, algorithm, new byte[] {1}, provider));
        assertEquals(
                new KmsKeyRef("key", 0, provider),
                new KmsSignature("key", 0, algorithm, new byte[] {1}, provider).keyRef());
        assertThrows(IllegalArgumentException.class, () -> KmsSecretManager.validateName(null));
        assertThrows(IllegalArgumentException.class, () -> KmsSecretManager.validateValue(null));
        assertThrows(
                IllegalArgumentException.class,
                () -> KmsSecretManager.validateValue("a".repeat(KmsSecretManager.MAX_VALUE_BYTES + 1)));
    }

    @Test
    void signingMetadataMustMatchTheRequestedAliasAndVersion() {
        var kms = new SigningProvider();
        assertThrows(KmsException.class, () -> kms.currentSigningKey("key"));
        for (var invalid : List.of(
                new KmsKeyMetadata("other", "RSA", 1, 1, 1, false, false, true, Map.of()),
                new KmsKeyMetadata("key", "RSA", 1, 1, 1, false, false, false, Map.of()),
                new KmsKeyMetadata("key", "RSA", 0, 0, 0, false, false, true, Map.of()))) {
            kms.metadata = invalid;
            assertEquals(
                    KmsException.Code.INVALID_RESPONSE,
                    assertThrows(KmsException.class, () -> kms.verificationKeys("key"))
                            .getCode());
        }
        var ref = new KmsKeyRef("key", 1);
        assertThrows(KmsException.class, () -> KmsVerificationKey.fromPem(ref, null));
        assertThrows(KmsException.class, () -> KmsVerificationKey.fromPem(ref, "invalid!"));
        assertThrows(KmsException.class, () -> new KmsVerificationKey(ref, null));
    }

    @Test
    void selectsOnlyRetainedVersionsAndSupportsNativeProviderReferences() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var kms = new SigningProvider();
        kms.pem = Base64.getEncoder()
                .encodeToString(generator.generateKeyPair().getPublic().getEncoded());
        kms.metadata = new KmsKeyMetadata(
                "key", "RSA", 3, 3, 2, false, false, true, Map.of(1, "expired", 2, kms.pem, 3, kms.pem, 4, "future"));
        assertEquals(
                List.of(2, 3),
                kms.verificationKeys("key").stream()
                        .map(k -> k.actual().version())
                        .toList());
        assertEquals(3, kms.currentSigningKey("key").actual().version());
        var provider = new KmsProviderVersion("id", "v1");
        kms.metadata = new KmsKeyMetadata("key", "RSA", 0, 0, 0, false, false, true, Map.of(), provider);
        assertEquals(
                new KmsKeyRef("key", 0, provider),
                kms.verificationKeys("key").getFirst().actual());
        assertFalse(kms.verify(
                "key", "unrecognized", KmsSignatureAlgorithm.RSA_SHA256_PSS, new byte[] {1}, new byte[] {2}));
    }

    private static final class SigningProvider implements KmsTemplate {
        private KmsKeyMetadata metadata;
        private String pem;

        public KmsKeyMetadata metadata(String name) {
            return metadata;
        }

        public String publicKey(KmsKeyRef key) {
            return pem;
        }

        public KmsCiphertext encrypt(KmsKeyRef key, byte[] plaintext) {
            throw new UnsupportedOperationException();
        }

        public byte[] decrypt(KmsKeyRef key, KmsCiphertext encrypted) {
            throw new UnsupportedOperationException();
        }

        public KmsSignature sign(KmsKeyRef key, KmsSignatureAlgorithm algorithm, byte[] message) {
            throw new UnsupportedOperationException();
        }

        public boolean verify(KmsKeyRef key, KmsSignature signature, byte[] message) {
            throw new AssertionError("Unknown fingerprint must not reach provider");
        }
    }
}
