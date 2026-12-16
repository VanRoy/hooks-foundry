package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import lombok.Data;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Internal delivery bus: the deliveries topic, its retry tiers and dead-letter topic.
 */
@Data
@ConfigurationProperties("hooks-foundry.delivery")
public class DeliveryProperties {

    /** Bootstrap servers of the cluster hosting the internal topics. */
    @Nullable String servers;
    /** Extra Kafka client properties (security.protocol, sasl.*, ssl.*, ...) for producer, consumer and admin. */
    Map<String, String> properties = new HashMap<>();
    String topic = "hooks-foundry.deliveries";
    String groupId = "hooks-foundry-delivery";
    int concurrency = 10;
    int partitions = 12;
    short replicationFactor = 1;
    Http http = new Http();
    Retry retry = new Retry();

    public String requireServers() {
        if (servers == null || servers.isBlank()) {
            throw new IllegalStateException("hooks-foundry.delivery.servers is required");
        }
        return servers;
    }

    @Data
    public static class Http {
        Duration connectTimeout = Duration.ofSeconds(5);
        Duration readTimeout = Duration.ofSeconds(15);
    }

    @Data
    public static class Retry {
        /** Total attempts, the first one included, before the delivery is dead-lettered. */
        int maxAttempts = 30;
        Duration initialInterval = Duration.ofSeconds(10);
        double multiplier = 2.0;
        Duration maxInterval = Duration.ofHours(1);
        /** Per-message random spread applied to each delay, as a fraction of it (0.3 = ±30%). */
        double jitter = 0.3;
    }
}
