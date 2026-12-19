package com.github.vanroy.hooksfoundry.domain.models;

import org.jspecify.annotations.Nullable;

import java.time.Duration;

/**
 * Outcome of one delivery attempt, for the messaging layer to acknowledge or reschedule its message.
 *
 * @param retryAfter delay requested by the destination ({@code Retry-After}), only for {@link Outcome#RETRY}
 */
public record DeliveryResult(Delivery delivery, Outcome outcome, @Nullable Duration retryAfter) {

    public enum Outcome {
        /** Sent, or discarded because the subscription is gone or not enabled. */
        DELIVERED,
        /** Already finished by an earlier attempt (redelivered message): not sent again. */
        SKIPPED,
        /** Permanent failure or retries exhausted: recorded as dead letter, nothing more is attempted. */
        DEAD_LETTERED,
        /** Transient failure: the messaging layer schedules another attempt. */
        RETRY
    }

    public static DeliveryResult of(Delivery delivery, Outcome outcome) {
        return new DeliveryResult(delivery, outcome, null);
    }

    public boolean needsRetry() {
        return outcome == Outcome.RETRY;
    }
}
