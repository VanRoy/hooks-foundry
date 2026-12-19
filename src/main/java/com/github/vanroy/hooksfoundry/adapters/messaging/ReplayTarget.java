package com.github.vanroy.hooksfoundry.adapters.messaging;

import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import org.jspecify.annotations.Nullable;

/**
 * A transport able to take back deliveries of some connectors (an SQS connector's own queue, the
 * Kafka retry topics).
 */
public interface ReplayTarget {

    boolean handles(@Nullable String connector);

    /** Enqueue the delivery, blocking until the transport acknowledged it. */
    void enqueue(Delivery delivery);
}
