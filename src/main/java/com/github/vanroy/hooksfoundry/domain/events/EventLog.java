package com.github.vanroy.hooksfoundry.domain.events;

import lombok.Builder;
import lombok.Value;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * Delivery history of one event to one subscription (one row per {@code eventId}).
 * Nullable fields are absent on rows written by older versions.
 */
@Value
@Builder(toBuilder = true)
public class EventLog {
    UUID id;
    UUID subscriptionId;
    @Nullable UUID eventId;
    @Nullable String eventType;
    String destination;
    EventLogStatus status;
    int attemptCount;
    @Nullable Instant lastAttemptAt;
    @Nullable Integer lastHttpStatus;
    @Nullable String errorMessage;
    @Nullable String payload;
    @Nullable String signature;
    /** Input connector the event came from; replays go back through its transport. */
    @Nullable String connector;
    Instant createdAt;
}
