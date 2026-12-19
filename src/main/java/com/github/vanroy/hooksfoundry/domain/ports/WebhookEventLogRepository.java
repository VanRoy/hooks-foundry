package com.github.vanroy.hooksfoundry.domain.ports;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface WebhookEventLogRepository {

    /**
     * Insert the log of a delivery's first attempt, or update the existing row with the same
     * event id (attempt count incremented, status / error / HTTP status overwritten).
     */
    void recordAttempt(EventLog attempt);

    List<EventLog> findBySubscriptionId(UUID subscriptionId);

    Optional<EventLog> findById(UUID id);

    /** Current status of each delivery that has a log row (missing ids have none yet). */
    Map<UUID, EventLogStatus> findStatusesByEventIds(Collection<UUID> eventIds);

    /** A {@code null} error message keeps the one already recorded. */
    void updateStatusByEventId(UUID eventId, EventLogStatus status, @Nullable String errorMessage);

    /** Newest first. */
    Slice<EventLog> search(Search search, int page, int size);

    long countByStatus(EventLogStatus status);

    /** Deliveries created since {@code since}, by status. */
    Map<EventLogStatus, Long> countByStatusSince(Instant since);

    /** Deliveries created since {@code since}, by hour (truncated) then status, oldest hour first. */
    List<HourlyCount> countByHourSince(Instant since);

    /**
     * Every criterion is optional.
     *
     * @param statuses any when empty
     * @param text     exact event id, or case-insensitive match on destination or error message
     */
    record Search(@Nullable String tenantId,
                  @Nullable UUID subscriptionId,
                  Set<EventLogStatus> statuses,
                  @Nullable String eventType,
                  @Nullable String text,
                  @Nullable Instant since) {
    }

    record HourlyCount(Instant hour, EventLogStatus status, long count) {
    }
}
