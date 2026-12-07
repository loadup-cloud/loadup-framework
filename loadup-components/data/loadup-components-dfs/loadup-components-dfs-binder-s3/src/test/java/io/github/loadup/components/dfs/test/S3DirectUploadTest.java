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
package io.github.loadup.components.dfs.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.loadup.components.dfs.DfsStorageException;
import io.github.loadup.components.dfs.s3.S3DfsProperties;
import io.github.loadup.components.dfs.s3.S3DfsTemplate;
import io.github.loadup.components.dfs.s3.S3DirectUpload;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

class S3DirectUploadTest {
    @Test
    void signsOnlyTemporaryObjectAndExactMultipartPart() {
        var settings = new S3DfsProperties();
        settings.setBucket("private-bucket");
        settings.setKeyPrefix("deployment");
        var client = mock(S3Client.class);
        try (var signer = S3Presigner.builder()
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .region(Region.US_EAST_1)
                .endpointOverride(URI.create("https://s3.example.test"))
                .serviceConfiguration(
                        S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build()) {
            var storage = new S3DfsTemplate(client, signer, settings);
            var direct = new S3DirectUpload(client, signer, storage, settings);
            var put = direct.signUpload("token-1", "text/plain", 42, Duration.ofMinutes(10));
            assertThat(put.url().getPath()).isEqualTo("/private-bucket/deployment/temp/token-1");
            assertThat(put.headers()).containsEntry("if-none-match", "*").doesNotContainKeys("host", "content-length");
            assertThat(URLDecoder.decode(put.url().getRawQuery(), StandardCharsets.UTF_8))
                    .contains("content-length", "if-none-match", "X-Amz-Expires=600");
            assertThat(put.toString()).doesNotContain("X-Amz-Signature");

            var part = direct.signPart("token-1", "multipart-id", 2, 4, Duration.ofMinutes(10));
            assertThat(part.url().getPath()).isEqualTo(put.url().getPath());
            assertThat(part.url().getQuery()).contains("uploadId=multipart-id", "partNumber=2", "content-length");
            assertThatThrownBy(() -> direct.signUpload("../resources", "text/plain", 1, Duration.ofMinutes(10)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void distinguishesMissingSourceFromAnAlreadyCopiedDestination() {
        var settings = new S3DfsProperties();
        settings.setBucket("private-bucket");
        settings.setCreateBucket(false);
        var client = mock(S3Client.class);
        var signer = mock(S3Presigner.class);
        var storage = new S3DfsTemplate(client, signer, settings);
        var direct = new S3DirectUpload(client, signer, storage, settings);
        when(client.headObject(ArgumentMatchers.<Consumer<HeadObjectRequest.Builder>>any()))
                .thenAnswer(call -> {
                    Consumer<HeadObjectRequest.Builder> configure = call.getArgument(0);
                    var request = HeadObjectRequest.builder();
                    configure.accept(request);
                    if ("resources/transfer-task/task/copied"
                            .equals(request.build().key())) {
                        return HeadObjectResponse.builder().contentLength(42L).build();
                    }
                    throw S3Exception.builder().statusCode(404).build();
                });

        assertThatThrownBy(() -> direct.archive("missing", "transfer-task", "task", 42))
                .isInstanceOfSatisfying(
                        DfsStorageException.class,
                        failure -> assertThat(failure.getResultCode())
                                .isEqualTo(DfsStorageException.Code.ARCHIVE_SOURCE_INVALID));
        assertThat(direct.archive("copied", "transfer-task", "task", 42))
                .isEqualTo("resources/transfer-task/task/copied");
    }
}
