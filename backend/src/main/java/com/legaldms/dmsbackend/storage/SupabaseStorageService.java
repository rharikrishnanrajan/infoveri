package com.legaldms.dmsbackend.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Private Supabase Storage REST client using the secret key. Files are streamed
 * directly from/to disk; whole objects are never buffered in memory.
 */
@Service
public class SupabaseStorageService implements StorageService {

    private static final Logger log = LoggerFactory.getLogger(SupabaseStorageService.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final int MAX_UPSTREAM_MESSAGE_LENGTH = 240;

    private final RestClient restClient;
    private final RestClient healthRestClient;
    private final String baseUrl;
    private final String bucket;

    public SupabaseStorageService(@Value("${supabase.url}") String supabaseUrl,
                                  @Value("${supabase.secret-key}") String secretKey,
                                  @Value("${supabase.bucket}") String bucket) {
        if (supabaseUrl == null || supabaseUrl.isBlank()) {
            throw new IllegalStateException("Supabase URL is not configured");
        }
        if (secretKey == null || secretKey.isBlank()) {
            throw new IllegalStateException("Supabase secret key is not configured");
        }
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalStateException("Supabase bucket is not configured");
        }
        String url = supabaseUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        String trimmedKey = secretKey.trim();
        if (trimmedKey.startsWith("sb_publishable_")) {
            log.error("SUPABASE_SECRET_KEY starts with 'sb_publishable_'; server-side storage operations require an 'sb_secret_' key");
        }

        this.baseUrl = url;
        this.bucket = bucket.trim();
        this.restClient = buildClient(this.baseUrl, trimmedKey, Duration.ofSeconds(5), Duration.ofSeconds(30));
        this.healthRestClient = buildClient(this.baseUrl, trimmedKey, Duration.ofSeconds(2), Duration.ofSeconds(2));
    }

    private static RestClient buildClient(String baseUrl,
                                          String trimmedKey,
                                          Duration connectTimeout,
                                          Duration readTimeout) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeout);
        requestFactory.setReadTimeout(readTimeout);
        RestClient.Builder builder = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .defaultHeader("apikey", trimmedKey);
        // Modern sb_secret_ keys are not JWTs and must only be sent in the apikey header.
        // Only legacy JWT service_role keys (eyJ...) should be sent as Bearer tokens.
        if (isLegacyJwt(trimmedKey)) {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + trimmedKey);
        }
        return builder.build();
    }

    private static boolean isLegacyJwt(String key) {
        return key.startsWith("eyJ") && key.chars().filter(ch -> ch == '.').count() == 2;
    }

    @Override
    public void upload(String objectName, Path file) {
        String normalized = normalizeObjectName(objectName);
        long contentLength;
        try {
            contentLength = Files.size(file);
        } catch (IOException ex) {
            throw new StorageException("Unable to read encrypted file for upload", ex,
                    500, "STORAGE_ERROR", null, "Local temporary file unreadable", false);
        }
        try {
            restClient.post()
                    .uri(uploadUri(normalized))
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .contentLength(contentLength)
                    .header("x-upsert", "false")
                    .body(new FileSystemResource(file))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            throw translateResponseException("upload", ex);
        } catch (ResourceAccessException ex) {
            throw new StorageException("Storage service unreachable during upload", ex,
                    503, "STORAGE_UNAVAILABLE", null, sanitizeMessage(ex.getMessage()), true);
        } catch (RestClientException ex) {
            throw new StorageException("Unable to upload file to storage", ex,
                    502, "STORAGE_ERROR", null, sanitizeMessage(ex.getMessage()), false);
        }
    }

    @Override
    public <T> T download(String objectName, StreamReader<T> reader) throws IOException {
        String normalized = normalizeObjectName(objectName);
        try {
            return restClient.get()
                    .uri(downloadUri(normalized))
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            String bodyText = readErrorBody(response.getBody());
                            throw buildExceptionFromStatus("download", status, bodyText, null);
                        }
                        InputStream body = response.getBody();
                        if (body == null) {
                            throw new StorageException("Storage returned an empty response", null,
                                    502, "STORAGE_ERROR", status, "Empty response body", false);
                        }
                        return reader.read(body);
                    });
        } catch (RestClientResponseException ex) {
            throw translateResponseException("download", ex);
        } catch (ResourceAccessException ex) {
            throw new StorageException("Storage service unreachable during download", ex,
                    503, "STORAGE_UNAVAILABLE", null, sanitizeMessage(ex.getMessage()), true);
        } catch (RestClientException ex) {
            throw new StorageException("Unable to download file from storage", ex,
                    502, "STORAGE_ERROR", null, sanitizeMessage(ex.getMessage()), false);
        }
    }

    @Override
    public void delete(String objectName) {
        String normalized = normalizeObjectName(objectName);
        try {
            restClient.delete()
                    .uri(uploadUri(normalized))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() != 404) {
                throw translateResponseException("delete", ex);
            }
        } catch (ResourceAccessException ex) {
            throw new StorageException("Storage service unreachable during delete", ex,
                    503, "STORAGE_UNAVAILABLE", null, sanitizeMessage(ex.getMessage()), true);
        } catch (RestClientException ex) {
            throw new StorageException("Unable to delete file from storage", ex,
                    502, "STORAGE_ERROR", null, sanitizeMessage(ex.getMessage()), false);
        }
    }

    @Override
    public StorageHealth checkHealth() {
        try {
            healthRestClient.get()
                    .uri(bucketUri())
                    .retrieve()
                    .toBodilessEntity();
            return StorageHealth.up(bucket);
        } catch (RestClientResponseException ex) {
            return StorageHealth.down(bucket, "HTTP " + ex.getStatusCode().value());
        } catch (RestClientException ex) {
            return StorageHealth.down(bucket, "Unreachable");
        }
    }

    private StorageException translateResponseException(String operation, RestClientResponseException ex) {
        return buildExceptionFromStatus(operation, ex.getStatusCode().value(),
                ex.getResponseBodyAsString(), ex);
    }

    private StorageException buildExceptionFromStatus(String operation,
                                                      int httpStatus,
                                                      String responseBody,
                                                      Throwable cause) {
        ParsedSupabaseError parsed = parseSupabaseError(responseBody);
        int effectiveStatus = parsed.innerStatus() != null && (parsed.innerStatus() == 413 || parsed.innerStatus() == 415)
                ? parsed.innerStatus()
                : httpStatus;
        String upstreamMsg = parsed.summary() != null ? parsed.summary() : "HTTP " + httpStatus;

        if (effectiveStatus == 413) {
            return new StorageException("Storage rejected file as too large during " + operation, cause,
                    413, "FILE_TOO_LARGE", httpStatus, upstreamMsg, false);
        }
        if (effectiveStatus == 415) {
            return new StorageException("Storage rejected file media type during " + operation, cause,
                    415, "FILE_TYPE_NOT_ALLOWED", httpStatus, upstreamMsg, false);
        }
        if (httpStatus == 502 || httpStatus == 503 || httpStatus == 504) {
            return new StorageException("Storage service unavailable during " + operation, cause,
                    503, "STORAGE_UNAVAILABLE", httpStatus, upstreamMsg, true);
        }
        return new StorageException("Storage operation '" + operation + "' failed with status " + httpStatus, cause,
                502, "STORAGE_ERROR", httpStatus, upstreamMsg, false);
    }

    private static ParsedSupabaseError parseSupabaseError(String body) {
        if (body == null || body.isBlank()) {
            return new ParsedSupabaseError(null, null);
        }
        try {
            JsonNode node = OBJECT_MAPPER.readTree(body);
            if (node != null && node.isObject()) {
                Integer innerStatus = null;
                JsonNode statusNode = node.get("statusCode");
                if (statusNode != null && !statusNode.isNull()) {
                    try {
                        innerStatus = Integer.parseInt(statusNode.asString().trim());
                    } catch (NumberFormatException ignored) {
                        // ignore non-numeric statusCode
                    }
                }
                String message = textOrNull(node.get("message"));
                String error = textOrNull(node.get("error"));
                String code = textOrNull(node.get("code"));
                StringBuilder summary = new StringBuilder();
                if (error != null) {
                    summary.append(error);
                }
                if (message != null) {
                    if (!summary.isEmpty()) {
                        summary.append(": ");
                    }
                    summary.append(message);
                }
                if (code != null && !summary.toString().contains(code)) {
                    if (!summary.isEmpty()) {
                        summary.append(" (").append(code).append(")");
                    } else {
                        summary.append(code);
                    }
                }
                return new ParsedSupabaseError(innerStatus,
                        summary.isEmpty() ? sanitizeMessage(body) : sanitizeMessage(summary.toString()));
            }
        } catch (Exception ignored) {
            // Fall through to sanitized raw text
        }
        return new ParsedSupabaseError(null, sanitizeMessage(body));
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        String text = node.asString();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static String readErrorBody(InputStream stream) {
        if (stream == null) {
            return null;
        }
        try {
            byte[] bytes = stream.readNBytes(2048);
            return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return null;
        }
    }

    private static String sanitizeMessage(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String cleaned = raw.replaceAll("[\\r\\n]+", " ").trim();
        if (cleaned.length() > MAX_UPSTREAM_MESSAGE_LENGTH) {
            return cleaned.substring(0, MAX_UPSTREAM_MESSAGE_LENGTH) + "...";
        }
        return cleaned;
    }

    private URI uploadUri(String objectName) {
        return URI.create(baseUrl + "/storage/v1/object/" + bucket + "/" + objectName);
    }

    private URI downloadUri(String objectName) {
        return URI.create(baseUrl + "/storage/v1/object/authenticated/" + bucket + "/" + objectName);
    }

    private URI bucketUri() {
        return URI.create(baseUrl + "/storage/v1/bucket/" + bucket);
    }

    private static String normalizeObjectName(String objectName) {
        if (objectName == null || objectName.isBlank()) {
            throw new IllegalArgumentException("Storage object name must not be blank");
        }
        String trimmed = objectName.trim();
        if (trimmed.startsWith("/") || trimmed.contains("//") || trimmed.contains("..") || trimmed.contains("\\")) {
            throw new IllegalArgumentException("Invalid storage object name");
        }
        return trimmed;
    }

    private record ParsedSupabaseError(Integer innerStatus, String summary) {
    }
}
