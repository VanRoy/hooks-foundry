package com.github.vanroy.hooksfoundry.endpoints.messaging;

import com.github.vanroy.hooksfoundry.adapters.messaging.DeliveryCodec;
import com.github.vanroy.hooksfoundry.domain.exceptions.NonRetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.usecases.DeliverEventUseCase;
import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.DeliveryKafkaConfiguration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes the deliveries topic and its retry topics (the retry topology is declared in
 * {@link DeliveryKafkaConfiguration}). The bean name is referenced as the DLT handler.
 */
@Slf4j
@Component("deliveryListener")
@RequiredArgsConstructor
public class DeliveryListener {

    private final DeliverEventUseCase deliverEventUseCase;

    @KafkaListener(
            id = "${hooks-foundry.delivery.group-id:hooks-foundry-delivery}",
            topics = "${hooks-foundry.delivery.topic:hooks-foundry.deliveries}",
            containerFactory = DeliveryKafkaConfiguration.LISTENER_CONTAINER_FACTORY)
    public void onDelivery(ConsumerRecord<String, String> record) {
        Delivery delivery;
        try {
            delivery = DeliveryCodec.decode(record.value());
        } catch (IllegalArgumentException e) {
            throw new NonRetryableDeliveryException(e.getMessage() == null ? "Malformed delivery" : e.getMessage(), null, e);
        }
        deliverEventUseCase.deliver(delivery);
    }

    public void onDeadLetter(ConsumerRecord<String, String> record) {
        Delivery delivery;
        try {
            delivery = DeliveryCodec.decode(record.value());
        } catch (IllegalArgumentException e) {
            log.error("Dropping malformed dead-lettered delivery at {}-{}@{}",
                    record.topic(), record.partition(), record.offset(), e);
            return;
        }
        // The last attempt already recorded the precise error; keep it rather than the wrapped DLT message
        deliverEventUseCase.deadLetter(delivery, null);
    }
}
