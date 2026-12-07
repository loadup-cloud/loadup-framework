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

import java.time.LocalDateTime;

/**
 * Stored global uniqueness record.
 *
 * @param id record id
 * @param bizType business type
 * @param uniqueKey unique key
 * @param bizId business id
 * @param requestData request data
 * @param createdAt creation time
 * @param updatedAt last update time
 */
public record GlobalUniqueRecord(
        String id,
        String bizType,
        String uniqueKey,
        String bizId,
        String requestData,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {}
