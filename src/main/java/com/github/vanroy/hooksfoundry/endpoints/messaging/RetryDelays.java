package com.github.vanroy.hooksfoundry.endpoints.messaging;

import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.DeliveryProperties;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Retry schedule of deliveries: exponential delays, each spread by a random jitter so that the
 * deliveries pending for a recovering endpoint don't hit it in waves.
 */
public final class RetryDelays {

    private final DeliveryProperties.Retry retry;

    public RetryDelays(DeliveryProperties.Retry retry) {
        this.retry = retry;
    }

    public int maxAttempts() {
        return retry.getMaxAttempts();
    }

    /** Nominal delay before the attempt following the (1-based) {@code failedAttempt}. */
    public long nominalMillis(int failedAttempt) {
        double delay = retry.getInitialInterval().toMillis() * Math.pow(retry.getMultiplier(), failedAttempt - 1);
        return (long) Math.min(delay, retry.getMaxInterval().toMillis());
    }

    /** Largest delay the jitter can produce after {@code failedAttempt}. */
    public long upperBoundMillis(int failedAttempt) {
        long nominal = nominalMillis(failedAttempt);
        return nominal + spread(nominal);
    }

    /**
     * Delay before the next attempt: the nominal delay ± jitter, pushed later when the destination
     * asked for it ({@code Retry-After}), but never beyond {@code capMillis}.
     */
    public long nextDelayMillis(int failedAttempt, @Nullable Duration retryAfter, long capMillis) {
        long nominal = nominalMillis(failedAttempt);
        long spread = spread(nominal);
        long delay = nominal + (spread > 0 ? ThreadLocalRandom.current().nextLong(-spread, spread + 1) : 0);
        if (retryAfter != null) {
            delay = Math.max(delay, retryAfter.toMillis());
        }
        return Math.max(0, Math.min(delay, capMillis));
    }

    private long spread(long nominal) {
        return (long) (nominal * retry.getJitter());
    }
}
