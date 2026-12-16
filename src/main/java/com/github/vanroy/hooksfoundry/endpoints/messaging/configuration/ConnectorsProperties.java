package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import lombok.Data;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Data
@Configuration(proxyBeanMethods = false)
@ConfigurationProperties("hooks-foundry.connectors")
public class ConnectorsProperties {

    List<Kafka> kafka = Collections.emptyList();

    @Data
    public static class Kafka {
        @Nullable String name;
        Integer concurrency = 10;
        @Nullable String servers;
        /** Extra Kafka client properties (security.protocol, sasl.*, ssl.*, ...). */
        Map<String, String> properties = new HashMap<>();
        @Nullable List<String> topics;
        @Nullable String topicPattern;
        Type eventType = Type.CLOUDEVENTS;
        /**
         * Blocking retries of an input record whose processing failed transiently (database or
         * delivery bus unavailable). Webhook delivery retries are configured in hooks-foundry.delivery.
         */
        IngestRetryProperties ingestRetry = new IngestRetryProperties();
        /** Receives input records that cannot be processed (unparseable, rule evaluation error, retries exhausted). */
        String dlqTopic = "hooks-foundry.ingest-dlq";

        public enum Type {
            CLOUDEVENTS
        }

        @Data
        public static class IngestRetryProperties {
            Integer maxAttempts = 5;
            Long initialBackoffMs = 1000L;
            Long maxBackoffMs = 30000L;
            Double jitterFactor = 0.3D;
        }
    }
}
