package com.github.vanroy.hooksfoundry.domain.models;

import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * One webhook to deliver: an event fanned out to a single subscription. This is the unit of retry.
 *
 * @param eventId        stable id, identical across retries and re-processing (receivers deduplicate on it)
 * @param subscriptionId target subscription
 * @param type           event type, e.g. {@code order.created}
 * @param payload        transformed body to POST
 * @param connector      name of the input connector the event came from: retries and replays go back
 *                       through its transport ({@code null} on records written by older versions)
 */
public record Delivery(UUID eventId, UUID subscriptionId, String type, String payload, @Nullable String connector) {
}
