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
    List<ServiceBus> serviceBus = Collections.emptyList();
    List<StorageQueue> storageQueue = Collections.emptyList();

    @Data
    public static class Kafka {
        /** Identifies the connector: consumer group suffix, and recorded with the events it reads. */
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
         * Blocking retries of an input record whose processing failed transiently (database
         * unavailable). Webhook delivery retries are configured in hooks-foundry.delivery.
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
     * An Amazon SQS queue. Webhooks are delivered straight from its messages, which are deleted once
     * their deliveries are stored and attempted; failed deliveries are retried from the delivery log.
     * Configure a redrive policy on the queue for the messages failing for unexpected reasons (database down).
     */
    @Data
    public static class Sqs {
        /** Required: identifies the connector, recorded with the events it reads. */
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
        /** Visibility of a message being processed; extended every third of it until processing ends. */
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

    /**
     * An Azure Service Bus queue. Webhooks are delivered straight from its messages, which are completed
     * once their deliveries are stored and attempted; failed deliveries are retried from the delivery log.
     * To consume a topic, forward one of its subscriptions to a queue.
     */
    @Data
    public static class ServiceBus {
        /** Required: identifies the connector, recorded with the events it reads. */
        @Nullable String name;
        /** Namespace, e.g. {@code my-namespace.servicebus.windows.net}, authenticated with Microsoft Entra ID. */
        @Nullable String namespace;
        /** Alternative to {@code namespace}: shared access signature connection string (or the emulator's). */
        @Nullable String connectionString;
        /** Required: the queue consumed. */
        @Nullable String queue;
        /** Client id of the user-assigned managed identity (or workload identity) to authenticate with. */
        @Nullable String managedIdentityClientId;
        InputFormat format = InputFormat.RAW;
        /** Messages processed at once. */
        int concurrency = 8;
        /** Messages fetched ahead of processing; 0 disables prefetching. */
        int prefetch = 0;
        /** The lock of a message being processed is renewed until it ends, at most this long. */
        Duration maxLockRenewDuration = Duration.ofMinutes(10);

        public String requireName() {
            if (name == null || name.isBlank()) {
                throw new IllegalStateException("hooks-foundry.connectors.service-bus[].name is required");
            }
            return name;
        }

        public String requireQueue() {
            if (queue == null || queue.isBlank()) {
                throw new IllegalStateException("hooks-foundry.connectors.service-bus[" + name + "].queue is required");
            }
            return queue;
        }
    }

    /**
     * An Azure Storage queue. Webhooks are delivered straight from its messages, which are deleted once
     * their deliveries are stored and attempted; failed deliveries are retried from the delivery log.
     */
    @Data
    public static class StorageQueue {
        /** Required: identifies the connector, recorded with the events it reads. */
        @Nullable String name;
        /** Queue URL, e.g. {@code https://account.queue.core.windows.net/orders}, authenticated with Microsoft Entra ID. */
        @Nullable String queueUrl;
        /** Alternative to {@code queueUrl}: storage account connection string (or Azurite's), with {@code queue}. */
        @Nullable String connectionString;
        /** Queue name, with {@code connectionString}. */
        @Nullable String queue;
        /** Client id of the user-assigned managed identity (or workload identity) to authenticate with. */
        @Nullable String managedIdentityClientId;
        InputFormat format = InputFormat.RAW;
        /** How message bodies are encoded: Event Grid and Azure Functions write Base64. */
        MessageEncoding messageEncoding = MessageEncoding.NONE;
        /** Polling loops; each processes up to {@code maxMessages} messages at once. */
        int concurrency = 4;
        /** Messages per receive, 1 to 32. */
        int maxMessages = 32;
        /** Storage queues have no long polling: wait between empty receives, doubled up to {@code maxPollInterval}. */
        Duration pollInterval = Duration.ofSeconds(1);
        Duration maxPollInterval = Duration.ofSeconds(10);
        /** Visibility of a message being processed; extended every third of it until processing ends. */
        Duration visibilityTimeout = Duration.ofSeconds(60);
        /**
         * Queue (same account) receiving the messages that can never be processed, then deleted from the
         * input queue. Defaults to {@code <queue>-poison}, the Azure Functions convention.
         */
        @Nullable String poisonQueue;
        /**
         * Receives of a message failing for unexpected reasons (database down) before it is moved to the
         * poison queue: storage queues have no redrive policy of their own.
         */
        int maxDequeueCount = 5;

        public String requireName() {
            if (name == null || name.isBlank()) {
                throw new IllegalStateException("hooks-foundry.connectors.storage-queue[].name is required");
            }
            return name;
        }

        public enum MessageEncoding { NONE, BASE64 }
    }
}
