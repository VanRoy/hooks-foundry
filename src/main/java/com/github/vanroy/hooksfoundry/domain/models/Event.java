package com.github.vanroy.hooksfoundry.domain.models;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;
import java.util.UUID;

/**
 * A signed, ready-to-send webhook request (Standard Webhooks).
 */
@Value
@Builder(toBuilder = true)
public class Event {
    /** {@code webhook-id}: stable across retries. */
    UUID id;
    UUID subscriptionId;
    String type;
    String destination;
    /** {@code webhook-timestamp}: time of this attempt, covered by the signature. */
    Instant timestamp;
    /** {@code webhook-signature}: space-separated {@code v1,<base64>} values. */
    String signature;
    String payload;
}
