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

/**
 * Reference to a specific version of a KMS key.
 *
 * @param name key name
 * @param version key version
 * @param providerVersion provider version metadata
 */
public record KmsKeyRef(String name, int version, KmsProviderVersion providerVersion) {
    public KmsKeyRef(String name) {
        this(name, 0);
    }

    public KmsKeyRef(String name, int version) {
        this(name, version, null);
    }

    public KmsKeyRef {
        validateName(name);
        if (version < 0 || (providerVersion != null && version != 0)) {
            throw new IllegalArgumentException("Invalid KMS key version");
        }
    }

    public static KmsKeyRef latest(String name) {
        return new KmsKeyRef(name);
    }

    static void validateName(String name) {
        if (name == null || !name.matches("[A-Za-z0-9_-]{1,128}")) {
            throw new IllegalArgumentException("Invalid KMS key name");
        }
    }
}
