package com.legaldms.dmsbackend.storage;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Actuator health indicator ("storage") that verifies the private Supabase
 * bucket is reachable without exposing URLs, keys, or secrets.
 */
@Component("storage")
@ConditionalOnProperty(name = "management.health.storage.enabled", havingValue = "true", matchIfMissing = true)
public class StorageHealthIndicator implements HealthIndicator {

    private final StorageService storageService;

    public StorageHealthIndicator(StorageService storageService) {
        this.storageService = storageService;
    }

    @Override
    public Health health() {
        StorageService.StorageHealth status = storageService.checkHealth();
        if (status.reachable()) {
            return Health.up()
                    .withDetail("bucket", status.bucket())
                    .build();
        }
        return Health.down()
                .withDetail("bucket", status.bucket())
                .withDetail("reason", status.reason() != null ? status.reason() : "unreachable")
                .build();
    }
}
