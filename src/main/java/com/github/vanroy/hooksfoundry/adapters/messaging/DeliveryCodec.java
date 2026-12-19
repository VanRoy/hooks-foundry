package com.github.vanroy.hooksfoundry.adapters.messaging;

import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON wire format of a delivery on the Kafka retry topics, and of a replayed delivery on an SQS queue.
 */
public final class DeliveryCodec {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private DeliveryCodec() {
    }

    public static String encode(Delivery delivery) {
        try {
            return MAPPER.writeValueAsString(delivery);
        } catch (JacksonException e) {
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
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Malformed delivery: " + e.getOriginalMessage(), e);
        }
    }
}
