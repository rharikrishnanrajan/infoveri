package com.legaldms.dmsbackend.security;

import java.util.Locale;
import java.util.Set;

/**
 * Baseline password complexity and common-password checks for password changes
 * and resets.
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 12;
    public static final int MAX_LENGTH = 200;

    private static final Set<String> COMMON_PASSWORDS = Set.of(
            "password", "password123", "password1234", "123456789012",
            "qwerty123456", "admin1234567", "letmein12345", "welcome12345",
            "infoveri1234", "changeme1234", "legaldms1234"
    );

    private PasswordPolicy() {
    }

    public static void validate(String password) {
        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException("Password must not be blank");
        }
        if (password.length() < MIN_LENGTH) {
            throw new IllegalArgumentException("Password must be at least " + MIN_LENGTH + " characters");
        }
        if (password.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Password must be at most " + MAX_LENGTH + " characters");
        }
        String normalized = password.trim().toLowerCase(Locale.ROOT);
        if (COMMON_PASSWORDS.contains(normalized)) {
            throw new IllegalArgumentException("Password is too common; choose a stronger password");
        }
    }
}
