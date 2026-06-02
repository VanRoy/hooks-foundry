package com.github.vanroy.hooksfoundry.domain.events;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;
import java.util.UUID;

@Value
@Builder(toBuilder = true)
public class EventLog {
    UUID id;
    UUID subscriptionId;
    UUID eventId;
    String destination;
    EventLogStatus status;
    int attemptCount;
    Instant lastAttemptAt;
    String errorMessage;
    String payload;
    String signature;
    Instant createdAt;
}
