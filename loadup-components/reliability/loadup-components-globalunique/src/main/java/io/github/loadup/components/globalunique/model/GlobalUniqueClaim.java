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
package io.github.loadup.components.globalunique.model;

/**
 * Request to claim a globally unique key.
 *
 * @param bizType business type
 * @param uniqueKey unique key
 * @param bizId business id
 * @param requestData request data
 */
public record GlobalUniqueClaim(String bizType, String uniqueKey, String bizId, String requestData) {
    private static final int BIZ_TYPE_MAX_LENGTH = 64;
    private static final int UNIQUE_KEY_MAX_LENGTH = 255;
    private static final int BIZ_ID_MAX_LENGTH = 100;

    public GlobalUniqueClaim {
        bizType = requireText(bizType, "bizType", BIZ_TYPE_MAX_LENGTH);
        uniqueKey = requireText(uniqueKey, "uniqueKey", UNIQUE_KEY_MAX_LENGTH);
        if (bizId != null && bizId.length() > BIZ_ID_MAX_LENGTH) {
            throw new IllegalArgumentException("bizId must not exceed " + BIZ_ID_MAX_LENGTH + " characters");
        }
    }

    private static String requireText(String value, String fieldName, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        String normalized = value.trim();
        if (normalized.length() > maxLength) {
            throw new IllegalArgumentException(fieldName + " must not exceed " + maxLength + " characters");
        }
        return normalized;
    }
}
