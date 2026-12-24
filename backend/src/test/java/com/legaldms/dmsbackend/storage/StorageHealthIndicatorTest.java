package com.legaldms.dmsbackend.storage;

import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

import java.io.IOException;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class StorageHealthIndicatorTest {

    @Test
    void reportsUpWhenBucketIsReachable() {
        StorageService service = stubService(StorageService.StorageHealth.up("documents"));
        StorageHealthIndicator indicator = new StorageHealthIndicator(service);

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).containsEntry("bucket", "documents");
    }

    @Test
    void reportsDownWhenBucketIsUnreachable() {
        StorageService service = stubService(StorageService.StorageHealth.down("documents", "HTTP 404"));
        StorageHealthIndicator indicator = new StorageHealthIndicator(service);

        Health health = indicator.health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails()).containsEntry("bucket", "documents");
        assertThat(health.getDetails()).containsEntry("reason", "HTTP 404");
    }

    private static StorageService stubService(StorageService.StorageHealth health) {
        return new StorageService() {
            @Override
            public void upload(String objectName, Path file) {
            }

            @Override
            public <T> T download(String objectName, StreamReader<T> reader) throws IOException {
                return null;
            }

            @Override
            public void delete(String objectName) {
            }

            @Override
            public StorageHealth checkHealth() {
                return health;
            }
        };
    }
}
