package com.legaldms.dmsbackend.config;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Base64;

/**
 * Validates that {@code SUPABASE_SECRET_KEY} is a server-side secret key
 * ({@code sb_secret_...}) or a legacy Supabase JWT with {@code role = "service_role"}.
 * Never includes the key value or decoded payload in any exception message.
 */
public final class SupabaseKeyValidator {

    private static final String PREFIX_SECRET = "sb_secret_";
    private static final String PREFIX_PUBLISHABLE = "sb_publishable_";
    private static final String REQUIRED_JWT_ROLE = "service_role";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private SupabaseKeyValidator() {
    }

    public static String validateSecretKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new IllegalStateException("SUPABASE_SECRET_KEY must not be empty");
        }
        String key = rawKey.trim();
        if (key.startsWith(PREFIX_PUBLISHABLE)) {
            throw new IllegalStateException(
                    "SUPABASE_SECRET_KEY must be a Supabase secret key (sb_secret_...), not a publishable key");
        }
        if (key.startsWith(PREFIX_SECRET)) {
            return key;
        }
        if (isLegacyJwt(key)) {
            validateLegacyJwtRole(key);
            return key;
        }
        throw new IllegalStateException(
                "SUPABASE_SECRET_KEY must start with 'sb_secret_' or be a legacy JWT with role 'service_role'");
    }

    public static boolean isLegacyJwt(String key) {
        return key != null
                && key.startsWith("eyJ")
                && key.chars().filter(ch -> ch == '.').count() == 2;
    }

    private static void validateLegacyJwtRole(String jwt) {
        String[] parts = jwt.split("\\.", -1);
        if (parts.length != 3 || parts[1].isEmpty()) {
            throw new IllegalStateException(
                    "SUPABASE_SECRET_KEY legacy JWT is malformed; expected role 'service_role'");
        }
        try {
            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            JsonNode payload = OBJECT_MAPPER.readTree(payloadBytes);
            JsonNode roleNode = payload != null ? payload.get("role") : null;
            String role = roleNode != null && !roleNode.isNull() ? roleNode.asString() : null;
            if (!REQUIRED_JWT_ROLE.equals(role)) {
                throw new IllegalStateException(
                        "SUPABASE_SECRET_KEY legacy JWT must have role 'service_role'");
            }
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException(
                    "SUPABASE_SECRET_KEY legacy JWT payload could not be parsed; expected role 'service_role'");
        }
    }
}
