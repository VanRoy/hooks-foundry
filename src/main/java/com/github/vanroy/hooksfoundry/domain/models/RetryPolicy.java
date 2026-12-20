package com.github.vanroy.hooksfoundry.domain.models;

import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Retry schedule of deliveries: exponential delays, each spread by a random jitter so that the
 * deliveries pending for a recovering endpoint don't hit it in waves.
 *
 * @param maxAttempts     total attempts, the first one included, before a delivery is dead-lettered
 * @param initialInterval delay after the first failed attempt
 * @param multiplier      growth factor of the delay from one attempt to the next
 * @param maxInterval     longest delay between two attempts, {@code Retry-After} included
 * @param jitter          random spread applied to each delay, as a fraction of it (0.3 = ±30%)
 */
public record RetryPolicy(int maxAttempts, Duration initialInterval, double multiplier, Duration maxInterval,
                          double jitter) {

    public RetryPolicy {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        if (jitter < 0 || jitter >= 1) {
            throw new IllegalArgumentException("jitter must be in [0, 1)");
        }
    }

    /** Whether another attempt is allowed after the (1-based) {@code failedAttempt}. */
    public boolean canRetry(int failedAttempt) {
        return failedAttempt < maxAttempts;
    }

    /** Nominal delay before the attempt following the (1-based) {@code failedAttempt}. */
    public Duration nominalDelay(int failedAttempt) {
        double delay = initialInterval.toMillis() * Math.pow(multiplier, failedAttempt - 1);
        return Duration.ofMillis((long) Math.min(delay, maxInterval.toMillis()));
    }

    /**
     * Delay before the next attempt: the nominal delay ± jitter, pushed later when the destination
     * asked for it ({@code Retry-After}), but never beyond {@link #maxInterval}.
     */
    public Duration nextDelay(int failedAttempt, @Nullable Duration retryAfter) {
        long nominal = nominalDelay(failedAttempt).toMillis();
        long spread = (long) (nominal * jitter);
        long delay = nominal + (spread > 0 ? ThreadLocalRandom.current().nextLong(-spread, spread + 1) : 0);
        if (retryAfter != null) {
            delay = Math.max(delay, retryAfter.toMillis());
        }
        return Duration.ofMillis(Math.max(0, Math.min(delay, maxInterval.toMillis())));
    }
}
