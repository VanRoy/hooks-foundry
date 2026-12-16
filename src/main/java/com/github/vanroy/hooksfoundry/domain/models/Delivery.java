package com.github.vanroy.hooksfoundry.domain.models;

import java.util.UUID;

/**
 * One webhook to deliver: an event fanned out to a single subscription.
 * This is the unit of retry; it travels on the internal deliveries topic.
 *
 * @param eventId        stable id, identical across retries and re-processing (receivers deduplicate on it)
 * @param subscriptionId target subscription; also the Kafka record key
 * @param type           event type, e.g. {@code order.created}
 * @param payload        transformed body to POST
 */
public record Delivery(UUID eventId, UUID subscriptionId, String type, String payload) {
}
