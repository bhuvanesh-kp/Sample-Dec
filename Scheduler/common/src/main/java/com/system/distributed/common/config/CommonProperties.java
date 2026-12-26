package com.system.distributed.common.config;

import java.util.UUID;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Environment-driven settings shared by all services.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "app")
public class CommonProperties {

    /** Stable identifier for this process instance (used as lease owner / log field). */
    private String instanceId = "";

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private String generatedInstanceId;

    private Nats nats = new Nats();
    private Pool pool = new Pool();

    /** Returns the configured instance id, or a stable per-process random id. */
    public String getEffectiveInstanceId() {
        if (instanceId != null && !instanceId.isBlank()) {
            return instanceId;
        }
        if (generatedInstanceId == null) {
            generatedInstanceId = UUID.randomUUID().toString();
        }
        return generatedInstanceId;
    }

    @Getter
    @Setter
    public static class Nats {
        private String url = "nats://localhost:4222";
    }

    @Getter
    @Setter
    public static class Pool {
        private int maximumPoolSize = 16;
        private int minimumIdle = 2;
        private long connectionTimeoutMs = 10_000;
        private long idleTimeoutMs = 600_000;
        private long maxLifetimeMs = 1_800_000;
        private long leakDetectionThresholdMs = 0;
    }
}
