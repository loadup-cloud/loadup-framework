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
package io.github.loadup.components.kms;

import java.util.Map;

/**
 * Metadata describing a KMS key.
 *
 * @param name key name
 * @param type key type
 * @param latestVersion latest key version
 * @param minEncryptionVersion minimum version used for encryption
 * @param minDecryptionVersion minimum version accepted for decryption
 * @param supportsEncryption whether encryption is supported
 * @param supportsDecryption whether decryption is supported
 * @param supportsSigning whether signing is supported
 * @param publicKeys public key material by version
 * @param providerVersion provider version metadata
 */
public record KmsKeyMetadata(
        String name,
        String type,
        int latestVersion,
        int minEncryptionVersion,
        int minDecryptionVersion,
        boolean supportsEncryption,
        boolean supportsDecryption,
        boolean supportsSigning,
        Map<Integer, String> publicKeys,
        KmsProviderVersion providerVersion) {
    public KmsKeyMetadata(
            String name,
            String type,
            int latestVersion,
            int minEncryptionVersion,
            int minDecryptionVersion,
            boolean supportsEncryption,
            boolean supportsDecryption,
            boolean supportsSigning,
            Map<Integer, String> publicKeys) {
        this(
                name,
                type,
                latestVersion,
                minEncryptionVersion,
                minDecryptionVersion,
                supportsEncryption,
                supportsDecryption,
                supportsSigning,
                publicKeys,
                null);
    }

    public KmsKeyMetadata {
        publicKeys = Map.copyOf(publicKeys);
    }
}
