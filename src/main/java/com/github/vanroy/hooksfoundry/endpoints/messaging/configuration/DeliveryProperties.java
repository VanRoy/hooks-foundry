package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import lombok.Data;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Webhook delivery: HTTP client, retry schedule, and the Kafka retry topics.
 * <p>
 * Deliveries are attempted right where the input message is consumed. Failed ones are retried
 * with the transport of their connector: the visibility timeout of the input message for SQS,
 * retry topics for Kafka (Kafka cannot delay a single record without blocking its partition).
 */
@Data
@ConfigurationProperties("hooks-foundry.delivery")
public class DeliveryProperties {

    Http http = new Http();
    Retry retry = new Retry();
    /** Retry topics of the Kafka connectors; unused (and not required) without Kafka connectors. */
    Kafka kafka = new Kafka();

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
        /** Longest delay between two attempts; at most 12h with SQS connectors (visibility timeout limit). */
        Duration maxInterval = Duration.ofHours(1);
        /** Per-message random spread applied to each delay, as a fraction of it (0.3 = ±30%). */
        double jitter = 0.3;
    }

    @Data
    public static class Kafka {
        /** Bootstrap servers of the cluster hosting the retry topics. */
        @Nullable String servers;
        /** Extra Kafka client properties (security.protocol, sasl.*, ssl.*, ...) for producer, consumer and admin. */
        Map<String, String> properties = new HashMap<>();
        /** Retry topics are named {@code <prefix>-<delay in ms>}, one per distinct delay of the schedule. */
        String retryTopicPrefix = "hooks-foundry.delivery-retry";
        String groupId = "hooks-foundry-delivery";
        int concurrency = 10;
        int partitions = 12;
        short replicationFactor = 1;

        public String requireServers() {
            if (servers == null || servers.isBlank()) {
                throw new IllegalStateException(
                        "hooks-foundry.delivery.kafka.servers is required when Kafka connectors are configured");
            }
            return servers;
        }
    }
}
