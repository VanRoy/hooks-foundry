package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

public record EventLogDTO(
        UUID id,
        UUID subscriptionId,
        @Nullable UUID eventId,
        @Nullable String eventType,
        String destination,
        String status,
        int attemptCount,
        @Nullable Instant lastAttemptAt,
        @Nullable Integer lastHttpStatus,
        @Nullable String errorMessage,
        Instant createdAt) {

    public static EventLogDTO of(EventLog log) {
        return new EventLogDTO(
                log.getId(),
                log.getSubscriptionId(),
                log.getEventId(),
                log.getEventType(),
                log.getDestination(),
                log.getStatus().name(),
                log.getAttemptCount(),
                log.getLastAttemptAt(),
                log.getLastHttpStatus(),
                log.getErrorMessage(),
                log.getCreatedAt());
    }
}
