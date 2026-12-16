package com.github.vanroy.hooksfoundry.adapters.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;

/**
 * JSON wire format of the internal deliveries topic.
 */
public final class DeliveryCodec {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private DeliveryCodec() {
    }

    public static String encode(Delivery delivery) {
        try {
            return MAPPER.writeValueAsString(delivery);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize delivery " + delivery.eventId(), e);
        }
    }

    /**
     * @throws IllegalArgumentException when the value is not a valid delivery
     */
    public static Delivery decode(String value) {
        try {
            Delivery delivery = MAPPER.readValue(value, Delivery.class);
            //noinspection ConstantValue: Jackson bypasses the record's non-null contract
            if (delivery.eventId() == null || delivery.subscriptionId() == null
                    || delivery.type() == null || delivery.payload() == null) {
                throw new IllegalArgumentException("Incomplete delivery: " + value);
            }
            return delivery;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Malformed delivery: " + e.getOriginalMessage(), e);
        }
    }
}
