package com.legaldms.dmsbackend.web;

import com.legaldms.dmsbackend.crypto.LegacyUnencryptedFileException;
import com.legaldms.dmsbackend.crypto.UnknownEncryptionKeyException;
import com.legaldms.dmsbackend.security.CorrelationIdFilter;
import com.legaldms.dmsbackend.service.RateLimitExceededException;
import com.legaldms.dmsbackend.storage.StorageException;
import com.legaldms.dmsbackend.web.dto.ErrorResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void rateLimitReturns429WithRetryAfterAndRequestId() {
        MDC.put(CorrelationIdFilter.MDC_KEY, "req-429");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/login");

        ResponseEntity<ErrorResponse> response =
                handler.handleRateLimit(new RateLimitExceededException(42), request);

        assertThat(response.getStatusCode().value()).isEqualTo(429);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("42");
        ErrorResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.status()).isEqualTo(429);
        assertThat(body.message()).isEqualTo("Too many requests. Try again later.");
        assertThat(body.path()).isEqualTo("/api/auth/login");
        assertThat(body.code()).isEqualTo("RATE_LIMIT_EXCEEDED");
        assertThat(body.requestId()).isEqualTo("req-429");
    }

    @Test
    void otherErrorsIncludeCurrentRequestIdWhenPresent() {
        MDC.put(CorrelationIdFilter.MDC_KEY, "req-404");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/cases/missing");

        ResponseEntity<ErrorResponse> response =
                handler.handleNotFound(new jakarta.persistence.EntityNotFoundException("Case not found"), request);

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().requestId()).isEqualTo("req-404");
    }

    @Test
    void storageRejectionReturns502WithReferenceAndNoInternalDetails() {
        MDC.put(CorrelationIdFilter.MDC_KEY, "req-store-502");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/documents");
        StorageException ex = new StorageException(
                "internal detail", null, 502, "STORAGE_ERROR", 400, "row-level security", false);

        ResponseEntity<ErrorResponse> response = handler.handleStorageFailure(ex, request);

        assertThat(response.getStatusCode().value()).isEqualTo(502);
        ErrorResponse body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.code()).isEqualTo("STORAGE_ERROR");
        assertThat(body.message()).contains("Reference: req-store-502");
        assertThat(body.message()).doesNotContain("row-level security");
        assertThat(body.message()).doesNotContain("internal detail");
    }

    @Test
    void storageOutageAndSizeAndTypeErrorsMapToAppropriateStatuses() {
        MDC.put(CorrelationIdFilter.MDC_KEY, "req-store-map");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/documents");

        ResponseEntity<ErrorResponse> tooLarge = handler.handleStorageFailure(
                new StorageException("too large", null, 413, "FILE_TOO_LARGE", 413, "too big", false), request);
        assertThat(tooLarge.getStatusCode().value()).isEqualTo(413);
        assertThat(tooLarge.getBody().code()).isEqualTo("FILE_TOO_LARGE");

        ResponseEntity<ErrorResponse> badType = handler.handleStorageFailure(
                new StorageException("bad type", null, 415, "FILE_TYPE_NOT_ALLOWED", 415, "bad mime", false), request);
        assertThat(badType.getStatusCode().value()).isEqualTo(415);
        assertThat(badType.getBody().code()).isEqualTo("FILE_TYPE_NOT_ALLOWED");

        ResponseEntity<ErrorResponse> notFound = handler.handleStorageFailure(
                new StorageException("missing", null, 404, "STORAGE_OBJECT_NOT_FOUND", 404, "not found", false), request);
        assertThat(notFound.getStatusCode().value()).isEqualTo(404);
        assertThat(notFound.getBody().code()).isEqualTo("STORAGE_OBJECT_NOT_FOUND");
        assertThat(notFound.getBody().message()).contains("not found in storage");

        ResponseEntity<ErrorResponse> outage = handler.handleStorageFailure(
                new StorageException("timeout", null, 503, "STORAGE_UNAVAILABLE", null, "timed out", true), request);
        assertThat(outage.getStatusCode().value()).isEqualTo(503);
        assertThat(outage.getBody().code()).isEqualTo("STORAGE_UNAVAILABLE");
    }

    @Test
    void legacyUnencryptedAndUnknownKeyReturnDistinctSafeErrors() {
        MDC.put(CorrelationIdFilter.MDC_KEY, "req-crypto");
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/documents/1/versions/2/verify");

        ResponseEntity<ErrorResponse> legacy = handler.handleLegacyUnencryptedFile(
                new LegacyUnencryptedFileException("Legacy unencrypted file"), request);
        assertThat(legacy.getStatusCode().value()).isEqualTo(422);
        assertThat(legacy.getBody().code()).isEqualTo("LEGACY_UNENCRYPTED_FILE");
        assertThat(legacy.getBody().message()).contains("Legacy unencrypted file");
        assertThat(legacy.getBody().message()).contains("Reference: req-crypto");

        ResponseEntity<ErrorResponse> unknownKey = handler.handleUnknownEncryptionKey(
                new UnknownEncryptionKeyException("No encryption key configured for key id 'k9'"), request);
        assertThat(unknownKey.getStatusCode().value()).isEqualTo(500);
        assertThat(unknownKey.getBody().code()).isEqualTo("ENCRYPTION_KEY_NOT_CONFIGURED");
        assertThat(unknownKey.getBody().message()).contains("Required encryption key is not configured");
        assertThat(unknownKey.getBody().message()).doesNotContain("k9");
        assertThat(unknownKey.getBody().message()).contains("Reference: req-crypto");
    }
}
