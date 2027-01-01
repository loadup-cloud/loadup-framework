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
package io.github.loadup.components.kms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.loadup.components.kms.autoconfigure.LocalKmsAutoConfiguration;
import io.github.loadup.components.kms.autoconfigure.LocalKmsSecretAutoConfiguration;
import io.github.loadup.components.kms.keystore.KeyStoreKmsSecretManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import javax.crypto.KeyGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class LocalKmsSecretManagerTest {
    @Test
    void encryptsWithFreshNoncesAndRejectsTheWrongKeyOrTamperedCiphertext(@TempDir Path root) throws Exception {
        var runner = localContext(root);
        runner.run(context -> {
            var kms = context.getBean(KmsTemplate.class);
            var key = KmsKeyRef.latest("credentials");
            byte[] plaintext = {0, 1, 2};

            var encrypted = kms.encrypt(key, plaintext);
            assertThat(kms.encrypt(key, plaintext).value()).isNotEqualTo(encrypted.value());
            assertThat(kms.decrypt(encrypted.keyRef(), encrypted)).containsExactly(plaintext);
            assertThat(kms.decrypt(key, kms.encrypt(key, new byte[0]))).isEmpty();
            assertThatThrownBy(() -> kms.decrypt(KmsKeyRef.latest("other-credentials"), encrypted))
                    .isInstanceOf(IllegalArgumentException.class);

            String envelope = encrypted.value();
            int payloadStart = envelope.lastIndexOf(':') + 1;
            char replacement = envelope.charAt(payloadStart) == 'A' ? 'B' : 'A';
            var changed = new KmsCiphertext(
                    encrypted.keyName(),
                    encrypted.version(),
                    envelope.substring(0, payloadStart) + replacement + envelope.substring(payloadStart + 1));
            assertThatThrownBy(() -> kms.decrypt(key, changed))
                    .isInstanceOf(KmsException.class)
                    .hasNoCause();
        });
    }

    @Test
    void writesOnlyCiphertextAndReadsTheLatestValueAfterRestart(@TempDir Path root) throws Exception {
        Path directory = root.resolve("secrets");
        var runner = localContext(root);
        runner.run(context ->
                assertThat(context).hasSingleBean(KmsTemplate.class).doesNotHaveBean(KmsSecretManager.class));
        var secretsRunner = withSecrets(runner, directory);
        secretsRunner.run(context -> {
            assertThat(context).hasSingleBean(KmsSecretManager.class);
            var secrets = context.getBean(KmsSecretManager.class);
            assertThatThrownBy(() -> secrets.update("missing-name", "no-create"))
                    .hasMessage("KMS operation failed: NOT_FOUND");
            secrets.create("payments-token", "原始凭据");
            assertThatThrownBy(() -> secrets.create("payments-token", "duplicate"))
                    .hasMessage("KMS operation failed: INVALID_REQUEST");
            assertThat(secrets.get("payments-token")).isEqualTo("原始凭据");
            secrets.update("payments-token", "更新凭据");
        });
        Path file = secretFile(directory);
        String updatedCiphertext = Files.readString(file);
        assertThat(updatedCiphertext).startsWith("local:v1:").doesNotContain("原始凭据", "更新凭据", "payments-token");
        secretsRunner.run(context -> {
            var secrets = context.getBean(KmsSecretManager.class);
            assertThat(secrets.get("payments-token")).isEqualTo("更新凭据");
            secrets.create("different-name", "不同凭据");
            try (var files = Files.list(directory)) {
                var otherFile = files.filter(path -> path.toString().endsWith(".enc") && !path.equals(file))
                        .findFirst()
                        .orElseThrow();
                Files.writeString(otherFile, updatedCiphertext);
            }
            assertThatThrownBy(() -> secrets.get("different-name"))
                    .hasMessage("KMS operation failed: INVALID_RESPONSE");
        });
    }

    @Test
    void distinguishesMissingSecretsFromInvalidFiles(@TempDir Path root) throws Exception {
        Path directory = root.resolve("secrets");
        withSecrets(localContext(root), directory).run(context -> {
            var secrets = context.getBean(KmsSecretManager.class);
            assertThatThrownBy(() -> secrets.get("test-token"))
                    .isInstanceOfSatisfying(
                            KmsException.class,
                            failure -> assertThat(failure.getCode()).isEqualTo(KmsException.Code.NOT_FOUND));

            secrets.create("test-token", "synthetic-token");
            Path file = secretFile(directory);
            Files.write(file, new byte[KeyStoreKmsSecretManager.MAX_CIPHERTEXT_LENGTH + 1]);
            assertThatThrownBy(() -> secrets.get("test-token"))
                    .isInstanceOfSatisfying(
                            KmsException.class,
                            failure -> assertThat(failure.getCode()).isEqualTo(KmsException.Code.INVALID_RESPONSE));

            Files.delete(file);
            Files.createDirectory(file);
            assertThatThrownBy(() -> secrets.update("test-token", "synthetic-replacement"))
                    .isInstanceOfSatisfying(
                            KmsException.class,
                            failure -> assertThat(failure.getCode()).isEqualTo(KmsException.Code.INVALID_RESPONSE));
        });
    }

    @Test
    void reportsUnavailableStorageWhenTheDirectoryOrLockCannotBeOpened(@TempDir Path root) throws Exception {
        var runner = localContext(root);
        Path blocked = Files.createFile(root.resolve("blocked"));
        withSecrets(runner, blocked)
                .run(context -> assertThat(context)
                        .getFailure()
                        .hasRootCauseInstanceOf(KmsException.class)
                        .hasRootCauseMessage("KMS operation failed: UNAVAILABLE"));

        Path directory = Files.createDirectory(root.resolve("secrets"));
        Files.createDirectory(directory.resolve(".write-lock"));
        withSecrets(runner, directory).run(context -> {
            var secrets = context.getBean(KmsSecretManager.class);
            assertThatThrownBy(() -> secrets.create("test-token", "synthetic-token"))
                    .isInstanceOfSatisfying(
                            KmsException.class,
                            failure -> assertThat(failure.getCode()).isEqualTo(KmsException.Code.UNAVAILABLE));
        });
    }

    @Test
    void enablingSecretsRequiresStorageAndAKeyAlias(@TempDir Path root) throws Exception {
        var runner = localContext(root).withPropertyValues("loadup.kms.secrets-enabled=true");
        runner.run(context ->
                assertThat(context).getFailure().hasRootCauseMessage("loadup.kms.local.secret-directory is required"));
        runner.withPropertyValues("loadup.kms.local.secret-directory=" + root.resolve("secrets"))
                .run(context -> assertThat(context)
                        .getFailure()
                        .hasRootCauseMessage("loadup.kms.secret-key-alias is required"));
    }

    private static ApplicationContextRunner localContext(Path root) throws Exception {
        Path keyStore = root.resolve("keys.p12");
        writeKeyStore(keyStore);
        return new ApplicationContextRunner()
                .withConfiguration(
                        AutoConfigurations.of(LocalKmsAutoConfiguration.class, LocalKmsSecretAutoConfiguration.class))
                .withPropertyValues(
                        "loadup.kms.enabled=true",
                        "KMS_KEYSTORE_PASSWORD=fixture-password",
                        "loadup.kms.local.key-store-location=" + keyStore.toUri());
    }

    private static ApplicationContextRunner withSecrets(ApplicationContextRunner runner, Path directory) {
        return runner.withPropertyValues(
                "loadup.kms.secrets-enabled=true",
                "loadup.kms.secret-key-alias=credentials",
                "loadup.kms.local.secret-directory=" + directory);
    }

    private static Path secretFile(Path directory) throws Exception {
        try (var files = Files.list(directory)) {
            return files.filter(path -> path.toString().endsWith(".enc"))
                    .findFirst()
                    .orElseThrow();
        }
    }

    private static void writeKeyStore(Path path) throws Exception {
        char[] password = "fixture-password".toCharArray();
        var generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        var store = KeyStore.getInstance("PKCS12");
        store.load(null, password);
        store.setEntry(
                "credentials",
                new KeyStore.SecretKeyEntry(generator.generateKey()),
                new KeyStore.PasswordProtection(password));
        store.setEntry(
                "other-credentials",
                new KeyStore.SecretKeyEntry(generator.generateKey()),
                new KeyStore.PasswordProtection(password));
        try (var output = Files.newOutputStream(path)) {
            store.store(output, password);
        }
    }
}
