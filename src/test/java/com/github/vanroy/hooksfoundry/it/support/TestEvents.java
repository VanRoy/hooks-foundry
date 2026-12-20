package com.github.vanroy.hooksfoundry.it.support;

/**
 * Payloads published to Kafka by the tests, serialized as JSON.
 */
public final class TestEvents {

    private TestEvents() {
    }

    /** A raw event: its type and data. */
    public record CloudEvent(String type, Object data) {
    }

    /** An order, as the order service publishes it. */
    public record Event(String clientId, Long orderId, String productName) {
    }
}
