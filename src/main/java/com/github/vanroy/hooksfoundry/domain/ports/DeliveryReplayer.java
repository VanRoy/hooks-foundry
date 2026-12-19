package com.github.vanroy.hooksfoundry.domain.ports;

import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import org.jspecify.annotations.Nullable;

/**
 * Sends a past delivery back through the transport of the connector it came from, where it is
 * attempted again with a fresh retry budget.
 */
public interface DeliveryReplayer {

    /** Whether a configured connector can take back deliveries of {@code connector}. */
    boolean canReplay(@Nullable String connector);

    /**
     * Enqueue the delivery and block until the transport has acknowledged it.
     *
     * @throws IllegalStateException when no connector can take it, or the transport failed
     */
    void replay(Delivery delivery);
}
