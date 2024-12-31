package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import lombok.AllArgsConstructor;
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
        EventType eventType = EventType.CLOUDEVENTS;

        private enum EventType {
            CLOUDEVENTS
        }
    }

}
