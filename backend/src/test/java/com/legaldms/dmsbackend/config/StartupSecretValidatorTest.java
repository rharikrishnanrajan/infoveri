package com.legaldms.dmsbackend.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StartupSecretValidatorTest {

    private static final String VALID_JWT = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String VALID_ENCRYPTION_KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    void acceptsWellFormedSecrets() {
        StartupSecretValidator validator = new StartupSecretValidator(validEnvironment());

        assertThatCode(validator::afterPropertiesSet).doesNotThrowAnyException();
    }

    @Test
    void rejectsShortEncryptionKey() {
        MockEnvironment environment = validEnvironment();
        environment.setProperty("FILE_ENCRYPTION_KEY_K1",
                Base64.getEncoder().encodeToString(new byte[16]));

        StartupSecretValidator validator = new StartupSecretValidator(environment);

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("exactly 32 bytes");
    }

    @Test
    void rejectsInvalidJwtBase64() {
        MockEnvironment environment = validEnvironment();
        environment.setProperty("app.jwt.secret", "not-base64!");

        StartupSecretValidator validator = new StartupSecretValidator(environment);

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET must be valid base64");
    }

    @Test
    void rejectsShortJwtSecret() {
        MockEnvironment environment = validEnvironment();
        environment.setProperty("app.jwt.secret",
                Base64.getEncoder().encodeToString(new byte[16]));

        StartupSecretValidator validator = new StartupSecretValidator(environment);

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 bytes");
    }

    @Test
    void rejectsMissingActiveEncryptionKey() {
        MockEnvironment environment = validEnvironment();
        environment.setProperty("FILE_ENCRYPTION_KEY_K1", "");

        StartupSecretValidator validator = new StartupSecretValidator(environment);

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Missing encryption key");
    }

    @Test
    void rejectsPublishableSupabaseKey() {
        MockEnvironment environment = validEnvironment();
        environment.setProperty("supabase.secret-key", "sb_publishable_not_a_secret_key");

        StartupSecretValidator validator = new StartupSecretValidator(environment);

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("secret key");
    }

    private MockEnvironment validEnvironment() {
        return new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost/test")
                .withProperty("spring.datasource.username", "test")
                .withProperty("spring.datasource.password", "test")
                .withProperty("supabase.url", "https://example.invalid")
                .withProperty("supabase.secret-key", "test")
                .withProperty("supabase.bucket", "documents")
                .withProperty("app.cors.allowed-origins", "http://localhost:5173")
                .withProperty("app.frontend-url", "http://localhost:5173")
                .withProperty("app.legal.terms-version", "1.0")
                .withProperty("app.legal.privacy-version", "1.0")
                .withProperty("app.jwt.secret", VALID_JWT)
                .withProperty("app.encryption.active-key-id", "k1")
                .withProperty("FILE_ENCRYPTION_KEY_K1", VALID_ENCRYPTION_KEY);
    }
}
