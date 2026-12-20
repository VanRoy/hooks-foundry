package com.github.vanroy.hooksfoundry.domain.ports;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.DueDelivery;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Delivery log, which is also the queue of deliveries awaiting an attempt: a delivery is due when it is
 * {@code PENDING} or {@code RETRYING} and its next attempt time has passed. Times are taken from the
 * database clock, shared by every instance.
 */
public interface WebhookEventLogRepository {

    /**
     * Store new deliveries, and their input events, as {@code PENDING}, due once {@code dueIn} has elapsed.
     * Idempotent: deliveries that already exist (the input was processed before) are left as they are.
     *
     * @return event ids of the deliveries created by this call
     */
    Set<UUID> createPending(Collection<Delivery> deliveries, Duration dueIn);

    /**
     * Claim up to {@code limit} due deliveries, oldest due first, and push their next attempt time
     * {@code lease} later: no other dispatcher claims them meanwhile, and they become due again if this
     * one crashes before recording the attempt.
     */
    List<DueDelivery> claimDue(int limit, Duration lease);

    /** Record the outcome of an attempt of the delivery with this event id. */
    void recordAttempt(Attempt attempt);

    /**
     * Make a delivery due right away with a fresh retry budget.
     *
     * @return whether it was requeued: {@code false} when it is missing or already succeeded
     */
    boolean requeue(UUID id);

    Optional<EventLog> findById(UUID id);

    /** Newest first. */
    Slice<EventLog> search(Search search, int page, int size);

    long countByStatus(EventLogStatus status);

    /** Deliveries created since {@code since}, by status. */
    Map<EventLogStatus, Long> countByStatusSince(Instant since);

    /** Deliveries created since {@code since}, by hour (truncated) then status, oldest hour first. */
    List<HourlyCount> countByHourSince(Instant since);

    /**
     * @param destination URL the attempt was sent to; {@code null} keeps the recorded one (subscription gone)
     * @param signature   {@code webhook-signature} header sent; {@code null} keeps the recorded one
     * @param retryIn     delay before the next attempt, only for {@link EventLogStatus#RETRYING}
     */
    record Attempt(UUID eventId, EventLogStatus status, @Nullable String destination, @Nullable String signature,
                   @Nullable Integer httpStatus, @Nullable String errorMessage, @Nullable Duration retryIn) {
    }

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
