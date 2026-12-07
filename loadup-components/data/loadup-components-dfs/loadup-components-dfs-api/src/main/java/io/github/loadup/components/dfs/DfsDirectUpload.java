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
package io.github.loadup.components.dfs;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/** Optional capability for browser uploads into temporary storage. */
public interface DfsDirectUpload {
    long MAX_ARCHIVABLE_BYTES = 5_000_000_000L;

    String startMultipart(String token, String contentType);

    UploadGrant signUpload(String token, String contentType, long size, Duration ttl);

    UploadGrant signPart(String token, String multipartId, int number, long size, Duration ttl);

    boolean complete(String token, String multipartId, long size, long partSize);

    /**
     * Copy a verified object to a deterministic destination. Repeating a successful copy is safe.
     *
     * @throws DfsStorageException with ARCHIVE_SOURCE_INVALID when no valid destination exists and
     *         the temporary source is confirmed missing or has an unexpected size
     */
    String archive(String token, String type, String referenceId, long size);

    void discard(String token, String multipartId);

    record UploadGrant(URI url, Map<String, String> headers, Instant expiresAt) {
        @Override
        public String toString() {
            return "UploadGrant[expiresAt=" + expiresAt + "]";
        }
    }
}
