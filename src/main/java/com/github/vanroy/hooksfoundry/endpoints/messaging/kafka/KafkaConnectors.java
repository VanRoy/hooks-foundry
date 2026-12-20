package com.github.vanroy.hooksfoundry.endpoints.messaging.kafka;

import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.ConnectorsProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

import java.util.List;
import java.util.stream.IntStream;

/**
 * The configured Kafka connectors, bound before the bean definitions are registered.
 */
public final class KafkaConnectors {

    private KafkaConnectors() {
    }

    public static List<ConnectorsProperties.Kafka> bind(Environment environment) {
        return Binder.get(environment)
                .bind("hooks-foundry.connectors.kafka", Bindable.listOf(ConnectorsProperties.Kafka.class))
                .orElse(List.of());
    }

    public static List<String> names(Environment environment) {
        List<ConnectorsProperties.Kafka> connectors = bind(environment);
        return IntStream.range(0, connectors.size())
                .mapToObj(i -> connectors.get(i).connectorName(i))
                .toList();
    }
}
