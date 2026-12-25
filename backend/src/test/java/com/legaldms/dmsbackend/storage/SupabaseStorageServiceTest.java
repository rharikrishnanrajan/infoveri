package com.legaldms.dmsbackend.storage;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SupabaseStorageServiceTest {

    private static final String SB_SECRET = "sb_secret_mock_key_for_unit_tests_only";
    private static final String LEGACY_JWT = "eyJhbGciOiJIUzI1NiJ9.eyJyb2xlIjoic2VydmljZV9yb2xlIn0.sig";

    private HttpServer server;
    private String baseUrl;
    private SupabaseStorageService storageService;
    private final AtomicReference<CapturedRequest> lastRequest = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        storageService = new SupabaseStorageService(baseUrl, SB_SECRET, "documents");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void uploadsEncryptedFileWithApikeyOnlyAndContentLengthForSbSecretKey() throws IOException {
        Path file = Files.createTempFile("infoveri-storage-test-", ".ive");
        try {
            byte[] content = "IVE1-test-content".getBytes(StandardCharsets.US_ASCII);
            Files.write(file, content);
            server.createContext("/storage/v1/object/documents/case-1/doc-1/v1.ive", exchange -> {
                byte[] body = exchange.getRequestBody().readAllBytes();
                lastRequest.set(new CapturedRequest(
                        exchange.getRequestMethod(),
                        exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("Authorization"),
                        exchange.getRequestHeaders().getFirst("apikey"),
                        exchange.getRequestHeaders().getFirst("Content-Type"),
                        exchange.getRequestHeaders().getFirst("Content-Length"),
                        exchange.getRequestHeaders().getFirst("x-upsert"),
                        body));
                respond(exchange, 200, new byte[0]);
            });

            storageService.upload("case-1/doc-1/v1.ive", file);

            CapturedRequest request = lastRequest.get();
            assertThat(request.method()).isEqualTo("POST");
            assertThat(request.path()).isEqualTo("/storage/v1/object/documents/case-1/doc-1/v1.ive");
            assertThat(request.authorization()).isNull();
            assertThat(request.apiKey()).isEqualTo(SB_SECRET);
            assertThat(request.contentType()).startsWith("application/octet-stream");
            assertThat(request.contentLength()).isEqualTo(String.valueOf(content.length));
            assertThat(request.upsert()).isEqualTo("false");
            assertThat(request.body()).isEqualTo(content);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void sendsBearerAndApikeyForLegacyJwtServiceRoleKey() throws IOException {
        SupabaseStorageService legacyService = new SupabaseStorageService(baseUrl, LEGACY_JWT, "documents");
        Path file = Files.createTempFile("infoveri-storage-jwt-", ".ive");
        try {
            byte[] content = "IVE1-jwt".getBytes(StandardCharsets.US_ASCII);
            Files.write(file, content);
            server.createContext("/storage/v1/object/documents/case-1/doc-1/v1.ive", exchange -> {
                lastRequest.set(new CapturedRequest(
                        exchange.getRequestMethod(),
                        exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("Authorization"),
                        exchange.getRequestHeaders().getFirst("apikey"),
                        exchange.getRequestHeaders().getFirst("Content-Type"),
                        exchange.getRequestHeaders().getFirst("Content-Length"),
                        exchange.getRequestHeaders().getFirst("x-upsert"),
                        exchange.getRequestBody().readAllBytes()));
                respond(exchange, 200, new byte[0]);
            });

            legacyService.upload("case-1/doc-1/v1.ive", file);

            assertThat(lastRequest.get().authorization()).isEqualTo("Bearer " + LEGACY_JWT);
            assertThat(lastRequest.get().apiKey()).isEqualTo(LEGACY_JWT);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @ParameterizedTest
    @CsvSource({
            "400, 403, Unauthorized, new row violates row-level security policy, 502, STORAGE_ERROR, false",
            "401, 401, Invalid JWT, signature verification failed, 502, STORAGE_ERROR, false",
            "403, 403, Forbidden, Access denied, 502, STORAGE_ERROR, false",
            "404, 404, Bucket not found, The specified bucket does not exist, 404, STORAGE_OBJECT_NOT_FOUND, false",
            "400, 404, not_found, Object not found, 404, STORAGE_OBJECT_NOT_FOUND, false",
            "409, 409, Duplicate, The resource already exists, 502, STORAGE_ERROR, false",
            "413, 413, Payload too large, The object exceeded the maximum allowed size, 413, FILE_TOO_LARGE, false",
            "400, 413, Payload too large, The object exceeded the maximum allowed size, 413, FILE_TOO_LARGE, false",
            "415, 415, Invalid mime type, mime type is not supported, 415, FILE_TYPE_NOT_ALLOWED, false",
            "400, 415, Invalid mime type, mime type is not supported, 415, FILE_TYPE_NOT_ALLOWED, false",
            "500, 500, Internal error, Unexpected storage failure, 502, STORAGE_ERROR, false",
            "503, 503, Service Unavailable, Upstream overloaded, 503, STORAGE_UNAVAILABLE, true"
    })
    void mapsSupabaseUploadErrorResponses(int httpStatus,
                                          int innerStatus,
                                          String error,
                                          String message,
                                          int expectedClientStatus,
                                          String expectedCode,
                                          boolean expectedOutage) throws IOException {
        Path file = Files.createTempFile("infoveri-storage-err-", ".ive");
        try {
            Files.writeString(file, "IVE1-err");
            String body = String.format(
                    "{\"statusCode\":\"%d\",\"error\":\"%s\",\"message\":\"%s\"}",
                    innerStatus, error, message);
            server.createContext("/storage/v1/object/documents/case-1/doc-1/v1.ive",
                    exchange -> respond(exchange, httpStatus, body.getBytes(StandardCharsets.UTF_8)));

            assertThatThrownBy(() -> storageService.upload("case-1/doc-1/v1.ive", file))
                    .isInstanceOf(StorageException.class)
                    .satisfies(throwable -> {
                        StorageException ex = (StorageException) throwable;
                        assertThat(ex.getClientStatus()).isEqualTo(expectedClientStatus);
                        assertThat(ex.getErrorCode()).isEqualTo(expectedCode);
                        assertThat(ex.getUpstreamStatus()).isEqualTo(httpStatus);
                        if (httpStatus == 401) {
                            assertThat(ex.getUpstreamMessage()).isNotBlank();
                        } else {
                            assertThat(ex.getUpstreamMessage()).contains(message);
                        }
                        assertThat(ex.isOutage()).isEqualTo(expectedOutage);
                    });
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void streamsDownloadThroughAuthenticatedEndpoint() throws IOException {
        byte[] content = "encrypted bytes".getBytes(StandardCharsets.UTF_8);
        server.createContext("/storage/v1/object/authenticated/documents/case/doc/v1.ive", exchange -> {
            lastRequest.set(new CapturedRequest(
                    exchange.getRequestMethod(),
                    exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("apikey"),
                    null, null, null, new byte[0]));
            exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
            respond(exchange, 200, content);
        });

        byte[] result = storageService.download("case/doc/v1.ive",
                input -> input.readAllBytes());

        assertThat(result).isEqualTo(content);
        assertThat(lastRequest.get().method()).isEqualTo("GET");
        assertThat(lastRequest.get().path())
                .isEqualTo("/storage/v1/object/authenticated/documents/case/doc/v1.ive");
        assertThat(lastRequest.get().authorization()).isNull();
        assertThat(lastRequest.get().apiKey()).isEqualTo(SB_SECRET);
    }

    @Test
    void downloadFailureBecomesStorageException() {
        server.createContext("/storage/v1/object/authenticated/documents/missing.ive",
                exchange -> respond(exchange, 404, "not found".getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> storageService.download("missing.ive", input -> input.readAllBytes()))
                .isInstanceOf(StorageException.class)
                .satisfies(t -> {
                    StorageException ex = (StorageException) t;
                    assertThat(ex.getUpstreamStatus()).isEqualTo(404);
                    assertThat(ex.getClientStatus()).isEqualTo(404);
                    assertThat(ex.getErrorCode()).isEqualTo("STORAGE_OBJECT_NOT_FOUND");
                });
    }

    @Test
    void deleteTreatsNotFoundAsSuccessAndOtherErrorsAsFailure() {
        server.createContext("/storage/v1/object/documents/", exchange -> {
            if (exchange.getRequestURI().getPath().endsWith("/missing.ive")) {
                respond(exchange, 404, new byte[0]);
            } else if (exchange.getRequestURI().getPath().endsWith("/server-error.ive")) {
                respond(exchange, 500, new byte[0]);
            } else {
                respond(exchange, 200, new byte[0]);
            }
        });

        storageService.delete("ok.ive");
        storageService.delete("missing.ive");
        assertThatThrownBy(() -> storageService.delete("server-error.ive"))
                .isInstanceOf(StorageException.class);
    }

    @Test
    void healthCheckReportsUpWhenBucketReachableAndDownOnFailure() {
        server.createContext("/storage/v1/bucket/documents", exchange -> {
            assertThat(exchange.getRequestHeaders().getFirst("apikey")).isEqualTo(SB_SECRET);
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isNull();
            respond(exchange, 200, "{\"id\":\"documents\"}".getBytes(StandardCharsets.UTF_8));
        });

        StorageService.StorageHealth up = storageService.checkHealth();
        assertThat(up.reachable()).isTrue();
        assertThat(up.bucket()).isEqualTo("documents");

        server.removeContext("/storage/v1/bucket/documents");
        server.createContext("/storage/v1/bucket/documents",
                exchange -> respond(exchange, 404, "{\"message\":\"Bucket not found\"}".getBytes(StandardCharsets.UTF_8)));

        StorageService.StorageHealth down = storageService.checkHealth();
        assertThat(down.reachable()).isFalse();
        assertThat(down.reason()).isEqualTo("HTTP 404");
    }

    @Test
    void rejectsInvalidObjectNames() {
        assertThatThrownBy(() -> storageService.upload(" ", Path.of("x")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageService.upload("/leading/slash.ive", Path.of("x")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageService.upload("case//doc/v1.ive", Path.of("x")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storageService.upload("case/../doc/v1.ive", Path.of("x")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static void respond(HttpExchange exchange, int status, byte[] body) throws IOException {
        if (status == 401) {
            exchange.getResponseHeaders().add("WWW-Authenticate", "Bearer");
        }
        if (status >= 400) {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
        }
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        } else {
            exchange.close();
        }
    }

    private record CapturedRequest(
            String method,
            String path,
            String authorization,
            String apiKey,
            String contentType,
            String contentLength,
            String upsert,
            byte[] body
    ) {
    }
}
