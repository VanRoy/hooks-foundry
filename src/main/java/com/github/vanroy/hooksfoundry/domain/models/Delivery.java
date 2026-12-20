package com.github.vanroy.hooksfoundry.domain.models;

import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * One webhook to deliver: an event fanned out to a single subscription. This is the unit of retry.
 *
 * @param eventId        {@code webhook-id}: stable id, identical across retries and re-processing (receivers
 *                       deduplicate on it)
 * @param inputEventId   input event (one input message matched by one rule) whose payload is sent: shared by
 *                       the deliveries of a fan-out, so the payload is stored once
 * @param subscriptionId target subscription
 * @param type           event type, e.g. {@code order.created}
 * @param payload        transformed body to POST
 * @param connector      name of the input connector the event came from ({@code null} for test webhooks)
 */
public record Delivery(UUID eventId, UUID inputEventId, UUID subscriptionId, String type, String payload,
                       @Nullable String connector) {
}
