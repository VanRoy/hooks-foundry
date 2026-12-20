package com.github.vanroy.hooksfoundry.domain.events;

import lombok.Builder;
import lombok.Value;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * Delivery history of one event to one subscription: one row per delivery, updated by each attempt.
 */
@Value
@Builder(toBuilder = true)
public class EventLog {
    /** Id of the delivery, used to look it up and replay it. */
    UUID id;
    UUID subscriptionId;
    /** {@code webhook-id} sent to the receiver, stable across attempts. */
    UUID eventId;
    String eventType;
    String destination;
    EventLogStatus status;
    /** Attempts made so far, replays included. */
    int attemptCount;
    @Nullable Instant lastAttemptAt;
    /** When the next attempt is due, while the delivery is {@code PENDING} or {@code RETRYING}. */
    @Nullable Instant nextAttemptAt;
    @Nullable Integer lastHttpStatus;
    @Nullable String errorMessage;
    String payload;
    @Nullable String signature;
    /** Input connector the event came from ({@code null} for test webhooks). */
    @Nullable String connector;
    Instant createdAt;
}
