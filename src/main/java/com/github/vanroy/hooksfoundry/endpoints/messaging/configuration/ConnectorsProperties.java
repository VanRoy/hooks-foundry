package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import com.github.vanroy.hooksfoundry.endpoints.messaging.input.InputFormat;
import lombok.Data;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Input connectors. Their lists are bound at bean registration time (see the Kafka and SQS
 * configurations); this class documents them and exposes them to the rest of the application.
 */
@Data
@Configuration(proxyBeanMethods = false)
@ConfigurationProperties("hooks-foundry.connectors")
public class ConnectorsProperties {

    List<Kafka> kafka = Collections.emptyList();
    List<Sqs> sqs = Collections.emptyList();

    @Data
    public static class Kafka {
        /** Identifies the connector: consumer group suffix, and recorded with each delivery for replays. */
        @Nullable String name;
        Integer concurrency = 10;
        @Nullable String servers;
        /** Extra Kafka client properties (security.protocol, sasl.*, ssl.*, ...). */
        Map<String, String> properties = new HashMap<>();
        @Nullable List<String> topics;
        @Nullable String topicPattern;
        /** Envelope of the records: decides what rules match and how event ids are derived. */
        InputFormat format = InputFormat.RAW;
        /**
         * Blocking retries of an input record whose processing failed transiently (database or
         * retry topics unavailable). Webhook delivery retries are configured in hooks-foundry.delivery.
         */
        IngestRetryProperties ingestRetry = new IngestRetryProperties();
        /** Receives input records that cannot be processed (unparseable, rule evaluation error, retries exhausted). */
        String dlqTopic = "hooks-foundry.ingest-dlq";

        /** The configured name, or {@code kafka-<index>} when none. */
        public String connectorName(int index) {
            return name != null ? name : "kafka-" + index;
        }

        @Data
        public static class IngestRetryProperties {
            Integer maxAttempts = 5;
            Long initialBackoffMs = 1000L;
            Long maxBackoffMs = 30000L;
            Double jitterFactor = 0.3D;
        }
    }

    /**
     * An Amazon SQS queue. Webhooks are delivered straight from its messages; failed deliveries are
     * retried by hiding the message for the retry delay (visibility timeout). Configure a redrive
     * policy on the queue as a safety net, with {@code maxReceiveCount} above
     * {@code hooks-foundry.delivery.retry.max-attempts}.
     */
    @Data
    public static class Sqs {
        /** Required: identifies the connector, recorded with each delivery for replays. */
        @Nullable String name;
        /** Required, e.g. {@code https://sqs.eu-west-1.amazonaws.com/123456789012/orders}. */
        @Nullable String queueUrl;
        /** AWS region; defaults to the SDK's region resolution (AWS_REGION, profile, instance metadata). */
        @Nullable String region;
        /** Endpoint override: VPC endpoint, or a local emulator. */
        @Nullable String endpoint;
        /** Spring SSL bundle (spring.ssl.bundle.*) whose trust material validates the endpoint certificate. */
        @Nullable String sslBundle;
        InputFormat format = InputFormat.RAW;
        /** Long-polling loops; each processes up to {@code maxMessages} messages at once. */
        int concurrency = 4;
        /** Messages per receive, 1 to 10. */
        int maxMessages = 10;
        /** Long-polling wait, at most 20s. */
        Duration waitTime = Duration.ofSeconds(20);
        /** Visibility of a message being processed; extended every half period until processing ends. */
        Duration visibilityTimeout = Duration.ofSeconds(60);
        /**
         * Optional queue receiving a copy of the messages that can never be processed (not JSON, wrong
         * envelope), which are then deleted. Without it, they stay in the queue until its redrive policy
         * moves them.
         */
        @Nullable String dlqQueueUrl;

        public String requireName() {
            if (name == null || name.isBlank()) {
                throw new IllegalStateException("hooks-foundry.connectors.sqs[].name is required");
            }
            return name;
        }

        public String requireQueueUrl() {
            if (queueUrl == null || queueUrl.isBlank()) {
                throw new IllegalStateException("hooks-foundry.connectors.sqs[" + name + "].queue-url is required");
            }
            return queueUrl;
        }
    }
}
