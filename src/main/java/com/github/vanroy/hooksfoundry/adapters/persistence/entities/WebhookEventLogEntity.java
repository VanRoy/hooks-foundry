package com.github.vanroy.hooksfoundry.adapters.persistence.entities;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

public record WebhookEventLogEntity(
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
        @Nullable String payload,
        @Nullable String signature,
        @Nullable String connector,
        Instant createdAt) {
}
