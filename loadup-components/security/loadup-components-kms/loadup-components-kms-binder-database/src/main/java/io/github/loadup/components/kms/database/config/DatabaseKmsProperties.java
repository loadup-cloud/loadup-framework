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
package io.github.loadup.components.kms.database.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("loadup.kms.database")
/**
 * Configuration properties for the database KMS binder.
 *
 * @param fileId stored key store file id
 * @param keyStorePasswordEnv environment variable holding the key store password
 * @param keyPasswordEnv environment variable holding the key password
 */
public record DatabaseKmsProperties(
        String fileId,
        @DefaultValue("KMS_KEYSTORE_PASSWORD") String keyStorePasswordEnv,
        String keyPasswordEnv) {}
