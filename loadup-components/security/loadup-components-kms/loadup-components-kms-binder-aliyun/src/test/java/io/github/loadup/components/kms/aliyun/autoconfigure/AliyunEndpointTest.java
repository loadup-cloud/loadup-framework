/*
 * Copyright (C) 2027 LoadUp Cloud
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
package io.github.loadup.components.kms.aliyun.autoconfigure;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.loadup.components.kms.aliyun.config.AliyunKmsProperties;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class AliyunEndpointTest {
    @Test
    void validatesTimeoutRegionAndEndpoint() {
        var config = new AliyunKmsAutoConfiguration();
        var env = new MockEnvironment();
        for (var duration : List.of(Duration.ZERO, Duration.ofMinutes(3)))
            assertThrows(
                    IllegalArgumentException.class, () -> new AliyunKmsProperties(null, null, duration, null, null));
        for (String region : Arrays.asList(null, "invalid", "cn-test")) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> config.aliyunKmsClient(
                            new AliyunKmsProperties(region, "example.org", null, null, null), env));
        }
        for (String endpoint : Arrays.asList(null, "kms.cn-test.aliyuncs.com", "kms-vpc.cn-test.aliyuncs.com")) {
            var properties = new AliyunKmsProperties(
                    "cn-test",
                    endpoint,
                    null,
                    null,
                    new AliyunKmsProperties.Credentials(AliyunKmsProperties.CredentialType.ACCESS_KEY, null));
            env.setProperty("ALIBABA_CLOUD_ACCESS_KEY_ID", " ");
            var error = assertThrows(IllegalArgumentException.class, () -> config.aliyunKmsClient(properties, env));
            assertTrue(error.getMessage().contains("ACCESS_KEY_ID"));
        }
        assertThrows(
                IllegalArgumentException.class,
                () -> AliyunKmsAutoConfiguration.credentialConfig(
                        new AliyunKmsProperties.Credentials(null, null), env));
    }
}
