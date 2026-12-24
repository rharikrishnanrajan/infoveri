package com.legaldms.dmsbackend.config;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.Environment;
import org.springframework.core.env.PropertySource;
import org.springframework.stereotype.Component;

import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Fail-fast validation for the prod profile.
 *
 * <p>Only checks that required secrets are present and well-formed. Values are
 * never logged or included in exception messages.</p>
 */
@Component
@Profile("prod")
public class StartupSecretValidator implements InitializingBean {

    private static final String ENCRYPTION_KEY_PREFIX = "FILE_ENCRYPTION_KEY_";
    private static final int ENCRYPTION_KEY_BYTES = 32;
    private static final int MIN_JWT_SECRET_BYTES = 32;

    private final Environment environment;

    public StartupSecretValidator(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        requireNonBlank("spring.datasource.url", "DB_URL");
        requireNonBlank("spring.datasource.username", "DB_USERNAME");
        requireNonBlank("spring.datasource.password", "DB_PASSWORD");
        requireNonBlank("supabase.url", "SUPABASE_URL");
        String supabaseKey = requireNonBlank("supabase.secret-key", "SUPABASE_SECRET_KEY");
        if (supabaseKey.trim().startsWith("sb_publishable_")) {
            throw new IllegalStateException(
                    "SUPABASE_SECRET_KEY must be a Supabase secret key (sb_secret_...), not a publishable key");
        }
        requireNonBlank("supabase.bucket", "SUPABASE_BUCKET");
        requireNonBlank("app.cors.allowed-origins", "APP_CORS_ALLOWED_ORIGINS");
        requireNonBlank("app.frontend-url", "APP_FRONTEND_URL");
        requireNonBlank("app.legal.terms-version", "APP_LEGAL_TERMS_VERSION");
        requireNonBlank("app.legal.privacy-version", "APP_LEGAL_PRIVACY_VERSION");

        validateJwtSecret();

        String activeKeyId = requireNonBlank("app.encryption.active-key-id", "FILE_ENCRYPTION_ACTIVE_KEY_ID");
        validateEncryptionKeys(activeKeyId);
    }

    private void validateJwtSecret() {
        String secret = requireNonBlank("app.jwt.secret", "JWT_SECRET");
        byte[] decoded = decodeBase64("JWT_SECRET", secret);
        if (decoded.length < MIN_JWT_SECRET_BYTES) {
            throw new IllegalStateException(
                    "JWT_SECRET must decode to at least " + MIN_JWT_SECRET_BYTES + " bytes for HS256");
        }
    }

    private void validateEncryptionKeys(String activeKeyId) {
        String activeVariable = ENCRYPTION_KEY_PREFIX + activeKeyId.toUpperCase(Locale.ROOT);
        String activeValue = findProperty(activeVariable);

        if (activeValue == null) {
            activeValue = findProperty("app.encryption.keys." + activeKeyId.toLowerCase(Locale.ROOT));
        }
        if (isBlank(activeValue)) {
            throw new IllegalStateException(
                    "Missing encryption key for active key id '" + activeKeyId + "' (expected " + activeVariable + ")");
        }

        Set<String> checked = new TreeSet<>();
        validateEncryptionKey(activeVariable, activeValue);
        checked.add(activeVariable);

        if (environment instanceof ConfigurableEnvironment configurable) {
            for (PropertySource<?> source : configurable.getPropertySources()) {
                if (!(source instanceof EnumerablePropertySource<?> enumerable)) {
                    continue;
                }
                for (String name : enumerable.getPropertyNames()) {
                    if (!name.startsWith(ENCRYPTION_KEY_PREFIX) || checked.contains(name)) {
                        continue;
                    }
                    Object rawValue = enumerable.getProperty(name);
                    String value = rawValue == null ? null : String.valueOf(rawValue);
                    validateEncryptionKey(name, value);
                    checked.add(name);
                }
            }
        }
    }

    private void validateEncryptionKey(String name, String value) {
        if (isBlank(value)) {
            throw new IllegalStateException(name + " must not be empty");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(value.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(name + " must be valid base64");
        }
        if (decoded.length != ENCRYPTION_KEY_BYTES) {
            throw new IllegalStateException(
                    name + " must decode to exactly " + ENCRYPTION_KEY_BYTES + " bytes, got " + decoded.length);
        }
    }

    private String findProperty(String name) {
        String value = environment.getProperty(name);
        if (!isBlank(value)) {
            return value;
        }
        String upper = environment.getProperty(name.toUpperCase(Locale.ROOT));
        if (!isBlank(upper)) {
            return upper;
        }
        String lower = environment.getProperty(name.toLowerCase(Locale.ROOT));
        return isBlank(lower) ? null : lower;
    }

    private String requireNonBlank(String propertyName, String variableName) {
        String value = environment.getProperty(propertyName);
        if (isBlank(value)) {
            throw new IllegalStateException("Missing required configuration: " + variableName + " (" + propertyName + ")");
        }
        return value;
    }

    private static byte[] decodeBase64(String name, String value) {
        try {
            return Base64.getDecoder().decode(value.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(name + " must be valid base64");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
