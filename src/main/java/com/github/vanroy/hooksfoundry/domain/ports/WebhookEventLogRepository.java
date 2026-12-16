package com.github.vanroy.hooksfoundry.domain.ports;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WebhookEventLogRepository {

    /**
     * Insert the log of a delivery's first attempt, or update the existing row with the same
     * event id (attempt count incremented, status / error / HTTP status overwritten).
     */
    void recordAttempt(EventLog attempt);

    List<EventLog> findBySubscriptionId(UUID subscriptionId);

    Optional<EventLog> findById(UUID id);

    /** A {@code null} error message keeps the one already recorded. */
    void updateStatusByEventId(UUID eventId, EventLogStatus status, @Nullable String errorMessage);
}
