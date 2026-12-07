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
package io.github.loadup.components.dfs.s3.autoconfigure;

import io.github.loadup.components.dfs.DfsDirectUpload;
import io.github.loadup.components.dfs.DfsTemplate;
import io.github.loadup.components.dfs.autoconfigure.DfsAutoConfiguration;
import io.github.loadup.components.dfs.s3.S3DfsProperties;
import io.github.loadup.components.dfs.s3.S3DfsTemplate;
import io.github.loadup.components.dfs.s3.S3DirectUpload;
import java.net.URI;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@AutoConfiguration(before = DfsAutoConfiguration.class)
@ConditionalOnClass(S3Client.class)
@ConditionalOnProperty(prefix = "loadup.dfs", name = "binder-type", havingValue = "s3")
@EnableConfigurationProperties(S3DfsProperties.class)
@ConditionalOnMissingBean(DfsTemplate.class)
/** Auto-configures the S3 storage binder. */
public class S3DfsAutoConfiguration {

    private static AwsCredentialsProvider credentialsProvider(S3DfsProperties properties) {
        boolean hasAccessKey = hasText(properties.getAccessKey());
        boolean hasSecretKey = hasText(properties.getSecretKey());
        if (hasAccessKey != hasSecretKey) {
            throw new IllegalArgumentException("S3 access-key and secret-key must be configured together");
        }
        if (hasAccessKey) {
            return StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(properties.getAccessKey(), properties.getSecretKey()));
        }
        return DefaultCredentialsProvider.builder().build();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public S3Client dfsS3Client(S3DfsProperties properties) {
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(properties.getRegion()))
                .credentialsProvider(credentialsProvider(properties))
                // S3-compatible stores may reject the SDK's automatic CRC32 request checksum.
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(properties.isPathStyleAccessEnabled())
                        .build());
        if (hasText(properties.getEndpoint())) {
            builder.endpointOverride(URI.create(properties.getEndpoint()));
        }
        return builder.build();
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public S3Presigner dfsS3Presigner(S3DfsProperties properties) {
        S3Presigner.Builder builder = S3Presigner.builder()
                .region(Region.of(properties.getRegion()))
                .credentialsProvider(credentialsProvider(properties))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(properties.isPathStyleAccessEnabled())
                        .build());
        String endpoint =
                hasText(properties.getPresignEndpoint()) ? properties.getPresignEndpoint() : properties.getEndpoint();
        if (hasText(endpoint)) {
            builder.endpointOverride(URI.create(endpoint));
        }
        return builder.build();
    }

    @Bean
    public S3DfsTemplate dfsTemplate(S3Client dfsS3Client, S3Presigner dfsS3Presigner, S3DfsProperties properties) {
        return new S3DfsTemplate(dfsS3Client, dfsS3Presigner, properties);
    }

    @Bean
    @ConditionalOnMissingBean(DfsDirectUpload.class)
    public DfsDirectUpload dfsDirectUpload(
            S3Client dfsS3Client, S3Presigner dfsS3Presigner, S3DfsTemplate dfsTemplate, S3DfsProperties properties) {
        return new S3DirectUpload(dfsS3Client, dfsS3Presigner, dfsTemplate, properties);
    }
}
