package com.legaldms.dmsbackend.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StartupSecretValidatorTest {

    private static final String VALID_JWT = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String VALID_ENCRYPTION_KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String VALID_SB_SECRET = "sb_secret_test_key_value";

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
    void rejectsEmptySupabaseSecretKey() {
        MockEnvironment environment = validEnvironment();
        environment.setProperty("supabase.secret-key", "   ");

        StartupSecretValidator validator = new StartupSecretValidator(environment);

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SUPABASE_SECRET_KEY");
    }

    @Test
    void rejectsPublishableSupabaseKeyWithoutPrintingKey() {
        String key = "sb_publishable_not_a_secret_key";
        MockEnvironment environment = validEnvironment();
        environment.setProperty("supabase.secret-key", key);

        StartupSecretValidator validator = new StartupSecretValidator(environment);

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("secret key")
                .hasMessageNotContaining(key);
    }

    @Test
    void rejectsNonSecretNonJwtSupabaseKeyWithoutPrintingKey() {
        String key = "random-invalid-supabase-key";
        MockEnvironment environment = validEnvironment();
        environment.setProperty("supabase.secret-key", key);

        StartupSecretValidator validator = new StartupSecretValidator(environment);

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sb_secret_")
                .hasMessageNotContaining(key);
    }

    @Test
    void rejectsLegacyJwtWithoutServiceRoleWithoutPrintingKey() {
        String anonJwt = legacyJwt("{\"role\":\"anon\"}");
        MockEnvironment environment = validEnvironment();
        environment.setProperty("supabase.secret-key", anonJwt);

        StartupSecretValidator validator = new StartupSecretValidator(environment);

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("service_role")
                .hasMessageNotContaining(anonJwt);
    }

    @Test
    void rejectsMalformedLegacyJwtWithoutPrintingKey() {
        String malformedJwt = "eyJhbGciOiJIUzI1NiJ9.not-valid-json!.sig";
        MockEnvironment environment = validEnvironment();
        environment.setProperty("supabase.secret-key", malformedJwt);

        StartupSecretValidator validator = new StartupSecretValidator(environment);

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("service_role")
                .hasMessageNotContaining(malformedJwt);
    }

    @Test
    void acceptsLegacyJwtWithServiceRole() {
        MockEnvironment environment = validEnvironment();
        environment.setProperty("supabase.secret-key", legacyJwt("{\"role\":\"service_role\"}"));

        StartupSecretValidator validator = new StartupSecretValidator(environment);

        assertThatCode(validator::afterPropertiesSet).doesNotThrowAnyException();
    }

    private static String legacyJwt(String jsonPayload) {
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"HS256\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(jsonPayload.getBytes(StandardCharsets.UTF_8));
        return header + "." + payload + ".signature";
    }

    private MockEnvironment validEnvironment() {
        return new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost/test")
                .withProperty("spring.datasource.username", "test")
                .withProperty("spring.datasource.password", "test")
                .withProperty("supabase.url", "https://example.invalid")
                .withProperty("supabase.secret-key", VALID_SB_SECRET)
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
