package com.legaldms.dmsbackend.storage;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;

/**
 * Private Supabase Storage REST client using the secret key. Files are streamed
 * directly from/to disk; whole objects are never buffered in memory.
 */
@Service
public class SupabaseStorageService implements StorageService {

    private final RestClient restClient;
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
        this.baseUrl = url;
        this.bucket = bucket.trim();
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(5));
        requestFactory.setReadTimeout(Duration.ofSeconds(30));
        this.restClient = RestClient.builder()
                .baseUrl(this.baseUrl)
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + secretKey.trim())
                .defaultHeader("apikey", secretKey.trim())
                .build();
    }

    @Override
    public void upload(String objectName, Path file) {
        requireObjectName(objectName);
        try {
            restClient.post()
                    .uri(uploadUri(objectName))
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .header("x-upsert", "false")
                    .body(new FileSystemResource(file))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException ex) {
            throw new StorageException("Unable to upload file to storage", ex);
        }
    }

    @Override
    public <T> T download(String objectName, StreamReader<T> reader) throws IOException {
        requireObjectName(objectName);
        try {
            return restClient.get()
                    .uri(downloadUri(objectName))
                    .exchange((request, response) -> {
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw new StorageException(
                                    "Storage download failed with status " + response.getStatusCode().value());
                        }
                        InputStream body = response.getBody();
                        if (body == null) {
                            throw new StorageException("Storage returned an empty response");
                        }
                        return reader.read(body);
                    });
        } catch (RestClientException ex) {
            throw new StorageException("Unable to download file from storage", ex);
        }
    }

    @Override
    public void delete(String objectName) {
        requireObjectName(objectName);
        try {
            restClient.delete()
                    .uri(uploadUri(objectName))
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() != 404) {
                throw new StorageException("Unable to delete file from storage");
            }
        } catch (RestClientException ex) {
            throw new StorageException("Unable to delete file from storage");
        }
    }

    private URI uploadUri(String objectName) {
        return URI.create(baseUrl + "/storage/v1/object/" + bucket + "/" + objectName);
    }

    private URI downloadUri(String objectName) {
        return URI.create(baseUrl + "/storage/v1/object/authenticated/" + bucket + "/" + objectName);
    }

    private static void requireObjectName(String objectName) {
        if (objectName == null || objectName.isBlank()) {
            throw new IllegalArgumentException("Storage object name must not be blank");
        }
    }
}
