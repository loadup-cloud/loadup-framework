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
package io.github.loadup.components.configcenter.apollo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ctrip.framework.apollo.openapi.client.ApolloOpenApiClient;
import com.ctrip.framework.apollo.openapi.client.exception.ApolloOpenApiException;
import com.ctrip.framework.apollo.openapi.dto.OpenReleaseDTO;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ApolloPublisherBoundaryTest {
    private ApolloConfigCenterProperties settings() {
        var p = new ApolloConfigCenterProperties();
        p.setAppId("app");
        p.setPortalUrl("https://portal.invalid");
        p.setPortalToken("test");
        p.setPortalOperator("operator");
        return p;
    }

    @Test
    void requiresCompletePublishingSettings() {
        assertThat(ApolloConfigPublisher.create(new ApolloConfigCenterProperties()))
                .isNull();
        for (int i = 0; i < 7; i++) {
            var p = settings();
            switch (i) {
                case 0 -> p.setPortalUrl(null);
                case 1 -> p.setPortalToken(null);
                case 2 -> p.setPortalOperator(null);
                case 3 -> p.setAppId(null);
                case 4 -> p.setEnv(" ");
                case 5 -> p.setCluster("");
                default -> p.setNamespace(null);
            }
            assertThatThrownBy(() -> ApolloConfigPublisher.create(p)).isInstanceOf(IllegalArgumentException.class);
        }
        for (String url : List.of(
                "/portal", "file://host", "https://user@portal", "https://portal/?q=1", "https://portal/#fragment")) {
            var p = settings();
            p.setPortalUrl(url);
            assertThatThrownBy(() -> ApolloConfigPublisher.create(p)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void deletionDistinguishesMissingReleasePendingDeletionAndPortalFailure() {
        var client = mock(ApolloOpenApiClient.class);
        var builder = mock(ApolloOpenApiClient.ApolloOpenApiClientBuilder.class, RETURNS_SELF);
        when(builder.build()).thenReturn(client);
        var release = new OpenReleaseDTO();
        var missing = mock(ApolloOpenApiException.class);
        when(missing.getStatus()).thenReturn(404, 503);
        when(client.getLatestActiveRelease("app", "DEV", "default", "application"))
                .thenReturn(null, release, release, release)
                .thenThrow(
                        new IllegalStateException(missing),
                        new IllegalStateException(missing),
                        new IllegalStateException("offline"));
        try (var api = mockStatic(ApolloOpenApiClient.class)) {
            api.when(ApolloOpenApiClient::newBuilder).thenReturn(builder);
            var publisher = ApolloConfigPublisher.create(settings());
            assertThat(publisher.remove("k")).isTrue();
            release.setConfigurations(null);
            assertThat(publisher.remove("k")).isTrue();
            release.setConfigurations(Map.of());
            assertThat(publisher.remove("k")).isTrue();
            release.setConfigurations(Map.of("k", "old"));
            assertThat(publisher.remove("k")).isTrue();
            verify(client).publishNamespace(eq("app"), eq("DEV"), eq("default"), eq("application"), any());
            assertThat(publisher.remove("k")).isTrue();
            assertThat(publisher.remove("k")).isFalse();
            assertThat(publisher.remove("k")).isFalse();
        }
    }
}
