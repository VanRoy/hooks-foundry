package com.github.vanroy.hooksfoundry.endpoints.messaging.kafka;

import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.ConnectorsProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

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

    /** Kafka infrastructure (retry topics, clients) only exists when at least one Kafka connector is configured. */
    public static class Configured implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return !bind(context.getEnvironment()).isEmpty();
        }
    }
}
