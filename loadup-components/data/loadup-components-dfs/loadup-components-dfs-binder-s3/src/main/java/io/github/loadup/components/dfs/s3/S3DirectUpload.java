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
package io.github.loadup.components.dfs.s3;

import io.github.loadup.components.dfs.DfsDirectUpload;
import io.github.loadup.components.dfs.DfsStorageException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import software.amazon.awssdk.awscore.presigner.PresignedRequest;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.Part;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** Issues direct uploads to S3-compatible storage. */
public final class S3DirectUpload implements DfsDirectUpload {
    private static final String SEGMENT = "[A-Za-z0-9_-]{1,128}";
    private final S3Client s3;
    private final S3Presigner presigner;
    private final S3DfsTemplate storage;
    private final String bucket;

    public S3DirectUpload(S3Client s3, S3Presigner presigner, S3DfsTemplate storage, S3DfsProperties properties) {
        this.s3 = s3;
        this.presigner = presigner;
        this.storage = storage;
        this.bucket = properties.getBucket();
    }

    @Override
    public String startMultipart(String token, String contentType) {
        return s3.createMultipartUpload(
                        request -> request.bucket(bucket).key(tempKey(token)).contentType(contentType))
                .uploadId();
    }

    @Override
    public UploadGrant signUpload(String token, String contentType, long size, Duration ttl) {
        return grant(presigner.presignPutObject(request -> request.signatureDuration(ttl)
                .putObjectRequest(put -> put.bucket(bucket)
                        .key(tempKey(token))
                        .contentType(contentType)
                        .contentLength(size)
                        .ifNoneMatch("*"))));
    }

    @Override
    public UploadGrant signPart(String token, String multipartId, int number, long size, Duration ttl) {
        UploadPartRequest part = UploadPartRequest.builder()
                .bucket(bucket)
                .key(tempKey(token))
                .uploadId(multipartId)
                .partNumber(number)
                .contentLength(size)
                .build();
        return grant(presigner.presignUploadPart(
                request -> request.signatureDuration(ttl).uploadPartRequest(part)));
    }

    private static UploadGrant grant(PresignedRequest signed) {
        var headers = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        signed.signedHeaders().forEach((name, values) -> {
            if (!"host".equalsIgnoreCase(name) && !"content-length".equalsIgnoreCase(name)) {
                headers.put(name, String.join(",", values));
            }
        });
        return new UploadGrant(URI.create(signed.url().toString()), Map.copyOf(headers), signed.expiration());
    }

    @Override
    public boolean complete(String token, String multipartId, long size, long partSize) {
        String key = tempKey(token);
        var uploaded = head(key);
        if (uploaded != null) {
            return uploaded.contentLength() == size;
        }
        if (multipartId == null) {
            return false;
        }
        List<Part> parts =
                s3.listPartsPaginator(request -> request.bucket(bucket).key(key).uploadId(multipartId)).parts().stream()
                        .toList();
        int count = Math.toIntExact((size - 1) / partSize + 1);
        if (parts.size() != count) {
            return false;
        }
        for (int index = 0; index < count; index++) {
            Part part = parts.get(index);
            if (part.partNumber() != index + 1 || part.size() != Math.min(partSize, size - index * partSize)) {
                return false;
            }
        }
        List<CompletedPart> completed = parts.stream()
                .map(part -> CompletedPart.builder()
                        .partNumber(part.partNumber())
                        .eTag(part.eTag())
                        .build())
                .toList();
        s3.completeMultipartUpload(request -> request.bucket(bucket)
                .key(key)
                .uploadId(multipartId)
                .ifNoneMatch("*")
                .multipartUpload(upload -> upload.parts(completed)));
        return true;
    }

    @Override
    public String archive(String token, String type, String referenceId, long size) {
        String source = tempKey(token);
        String destination = storage.scopedKey("resources/" + segment(type) + "/" + segment(referenceId) + "/" + token);
        var target = head(destination);
        if (target != null) {
            requireSize(target, size);
            return destination;
        }
        var uploaded = head(source);
        if (uploaded == null || uploaded.contentLength() != size) {
            throw new DfsStorageException(DfsStorageException.Code.ARCHIVE_SOURCE_INVALID);
        }
        s3.copyObject(request -> request.sourceBucket(bucket)
                .sourceKey(source)
                .destinationBucket(bucket)
                .destinationKey(destination)
                .copySourceIfMatch(uploaded.eTag()));
        return destination;
    }

    private static void requireSize(HeadObjectResponse object, long size) {
        if (object == null || object.contentLength() != size) {
            throw new DfsStorageException(DfsStorageException.Code.OPERATION_FAILED);
        }
    }

    @Override
    public void discard(String token, String multipartId) {
        String key = tempKey(token);
        if (multipartId != null) {
            try {
                s3.abortMultipartUpload(
                        request -> request.bucket(bucket).key(key).uploadId(multipartId));
            } catch (S3Exception failure) {
                if (failure.statusCode() != 404) {
                    throw failure;
                }
            }
        }
        storage.delete(key);
    }

    private HeadObjectResponse head(String key) {
        try {
            return s3.headObject(request -> request.bucket(bucket).key(key));
        } catch (S3Exception failure) {
            if (failure.statusCode() == 404) {
                return null;
            }
            throw failure;
        }
    }

    private String tempKey(String token) {
        return storage.scopedKey("temp/" + segment(token));
    }

    private static String segment(String value) {
        if (value == null || !value.matches(SEGMENT)) {
            throw new IllegalArgumentException("Invalid S3 key segment");
        }
        return value;
    }
}
