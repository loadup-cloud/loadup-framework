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
package io.github.loadup.components.dfs.model;

import java.io.InputStream;
import java.util.Map;
import java.util.Objects;

/**
 * Request to upload a file.
 *
 * @param filename file name
 * @param content content stream
 * @param contentLength content length
 * @param contentType content type
 * @param path storage path
 * @param metadata user metadata
 */
public record FileUploadRequest(
        String filename,
        InputStream content,
        long contentLength,
        String contentType,
        String path,
        Map<String, String> metadata) {

    public FileUploadRequest {
        Objects.requireNonNull(filename, "filename must not be null");
        Objects.requireNonNull(content, "content must not be null");
        if (filename.isBlank()) {
            throw new IllegalArgumentException("filename must not be blank");
        }
        if (contentLength < 0) {
            throw new IllegalArgumentException("contentLength must not be negative");
        }
        contentType = contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType;
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public static FileUploadRequest of(String filename, InputStream content, long contentLength, String contentType) {
        return new FileUploadRequest(filename, content, contentLength, contentType, null, Map.of());
    }
}
