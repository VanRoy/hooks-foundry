package com.github.vanroy.hooksfoundry.adapters.messaging;

import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.ports.DeliveryPublisher;
import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.DeliveryKafkaConfiguration;
import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.DeliveryProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class KafkaDeliveryPublisher implements DeliveryPublisher {

    private static final long SEND_TIMEOUT_SECONDS = 30;

    private final KafkaTemplate<String, String> template;
    private final String topic;

    public KafkaDeliveryPublisher(@Qualifier(DeliveryKafkaConfiguration.KAFKA_TEMPLATE) KafkaTemplate<String, String> template,
                                  DeliveryProperties properties) {
        this.template = template;
        this.topic = properties.getTopic();
    }

    @Override
    public void publish(Collection<Delivery> deliveries) {
        // Keyed by subscription: one subscription's deliveries share a partition
        CompletableFuture<?>[] sends = deliveries.stream()
                .map(d -> template.send(topic, d.subscriptionId().toString(), DeliveryCodec.encode(d)))
                .toArray(CompletableFuture[]::new);
        try {
            CompletableFuture.allOf(sends).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while publishing deliveries", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Failed to publish deliveries to " + topic, e);
        }
    }
}
