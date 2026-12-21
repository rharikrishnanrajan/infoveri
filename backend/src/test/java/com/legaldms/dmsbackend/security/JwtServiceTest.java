package com.legaldms.dmsbackend.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String SECRET_32_BYTES =
            Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII));

    @Test
    void generatesAndValidatesAccessTokenWithUserIdRoleAndType() {
        JwtService jwtService = new JwtService(properties(SECRET_32_BYTES, 60));
        UUID userId = UUID.randomUUID();

        String token = jwtService.generateAccessToken(userId, "PROSECUTOR");
        JwtService.JwtClaims claims = jwtService.parseToken(token);

        assertThat(claims.userId()).isEqualTo(userId);
        assertThat(claims.role()).isEqualTo("PROSECUTOR");
        assertThat(claims.type()).isEqualTo("access");
        assertThat(claims.expiration()).isAfter(new java.util.Date());
        assertThat(jwtService.validateToken(token)).isTrue();
    }

    @Test
    void generatesRefreshTokenWithRefreshType() {
        JwtService jwtService = new JwtService(properties(SECRET_32_BYTES, 60));
        UUID userId = UUID.randomUUID();

        JwtService.JwtClaims claims = jwtService.parseToken(jwtService.generateRefreshToken(userId));

        assertThat(claims.userId()).isEqualTo(userId);
        assertThat(claims.type()).isEqualTo("refresh");
        assertThat(claims.role()).isNull();
    }

    @Test
    void rejectsTamperedToken() {
        JwtService jwtService = new JwtService(properties(SECRET_32_BYTES, 60));
        String token = jwtService.generateAccessToken(UUID.randomUUID(), "ADMIN");
        String tampered = token.substring(0, token.length() - 2)
                + (token.endsWith("aa") ? "bb" : "aa");

        assertThat(jwtService.validateToken(tampered)).isFalse();
    }

    @Test
    void rejectsTokenSignedWithDifferentKey() {
        JwtService issuer = new JwtService(properties(SECRET_32_BYTES, 60));
        JwtService verifier = new JwtService(properties(
                Base64.getEncoder().encodeToString("abcdef0123456789abcdef0123456789".getBytes(StandardCharsets.US_ASCII)),
                60));

        String token = issuer.generateAccessToken(UUID.randomUUID(), "ADMIN");

        assertThat(verifier.validateToken(token)).isFalse();
    }

    @Test
    void rejectsExpiredToken() {
        JwtService jwtService = new JwtService(properties(SECRET_32_BYTES, -1));

        String token = jwtService.generateAccessToken(UUID.randomUUID(), "ADMIN");

        assertThat(jwtService.validateToken(token)).isFalse();
        assertThatThrownBy(() -> jwtService.parseToken(token)).isInstanceOf(Exception.class);
    }

    @Test
    void rejectsAlgNoneAndMissingExpiration() {
        JwtService jwtService = new JwtService(properties(SECRET_32_BYTES, 60));
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"sub\":\"" + UUID.randomUUID() + "\",\"type\":\"access\"}")
                        .getBytes(StandardCharsets.UTF_8));
        String unsigned = header + "." + payload + ".";

        assertThat(jwtService.validateToken(unsigned)).isFalse();
    }

    @Test
    void rejectsMissingOrShortOrInvalidSecret() {
        assertThatThrownBy(() -> new JwtService(properties(null, 60)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be empty");
        assertThatThrownBy(() -> new JwtService(properties(
                Base64.getEncoder().encodeToString(new byte[16]), 60)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least 32 bytes");
        assertThatThrownBy(() -> new JwtService(properties("not-base64!", 60)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("valid base64");
    }

    private JwtProperties properties(String secret, int accessTokenTtlMinutes) {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(secret);
        properties.setAccessTokenTtlMinutes(accessTokenTtlMinutes);
        properties.setRefreshTokenTtlDays(30);
        return properties;
    }
}
