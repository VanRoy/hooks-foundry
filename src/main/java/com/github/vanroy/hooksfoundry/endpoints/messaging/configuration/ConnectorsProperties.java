package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.Collections;
import java.util.List;

@Data
@Configuration(proxyBeanMethods = false)
@ConfigurationProperties("hooks-foundry.connectors")
public class ConnectorsProperties {

    List<Kafka> kafka = Collections.emptyList();

    @Data
    public static class Kafka {
        String name;
        Integer concurrency = 10;
        String servers;
        List<String> topics;
        String topicPattern;
        Type eventType = Type.CLOUDEVENTS;
        WebhookRetryProperties webhookRetry = new WebhookRetryProperties();
        String dlqTopic = "webhook-dlq";

        public enum Type {
            CLOUDEVENTS
         }

        @Data
        public static class WebhookRetryProperties {
            Integer maxAttempts = 10;
            Long initialBackoffMs = 1000L;
            Long maxBackoffMs = 60000L;
            Double jitterFactor = 0.3D;
          }
     }
}
