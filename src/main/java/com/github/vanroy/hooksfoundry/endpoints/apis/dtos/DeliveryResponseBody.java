package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * One delivery: an event sent to one subscription, with the outcome of its last attempt.
 *
 * @param id      id of the delivery, used to replay it
 * @param eventId {@code webhook-id} of the webhook, stable across attempts
 * @param nextAttemptAt when the next attempt is due, while the delivery is {@code PENDING} or {@code RETRYING}
 * @param payload       body sent, only when a single delivery is requested
 */
public record DeliveryResponseBody(
        UUID id,
        UUID subscriptionId,
        UUID eventId,
        String eventType,
        String destination,
        String status,
        int attemptCount,
        @Nullable Instant lastAttemptAt,
        @Nullable Instant nextAttemptAt,
        @Nullable Integer lastHttpStatus,
        @Nullable String errorMessage,
        Instant createdAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String payload) {

    public static DeliveryResponseBody of(EventLog log) {
        return of(log, null);
    }

    public static DeliveryResponseBody withPayload(EventLog log) {
        return of(log, log.getPayload());
    }

    private static DeliveryResponseBody of(EventLog log, @Nullable String payload) {
        return new DeliveryResponseBody(
                log.getId(),
                log.getSubscriptionId(),
                log.getEventId(),
                log.getEventType(),
                log.getDestination(),
                log.getStatus().name(),
                log.getAttemptCount(),
                log.getLastAttemptAt(),
                EventLogStatus.ACTIVE.contains(log.getStatus()) ? log.getNextAttemptAt() : null,
                log.getLastHttpStatus(),
                log.getErrorMessage(),
                log.getCreatedAt(),
                payload);
    }
}
