package com.github.vanroy.hooksfoundry.domain.models;

/**
 * A delivery claimed for its next attempt.
 *
 * @param attempt 1-based number of the attempt about to be made, counted since the delivery was created or
 *                last replayed, and compared with {@link RetryPolicy#maxAttempts()}
 */
public record DueDelivery(Delivery delivery, int attempt) {
}
