package com.github.vanroy.hooksfoundry.domain.ports;

import com.github.vanroy.hooksfoundry.domain.models.Delivery;

import java.util.Collection;

public interface DeliveryPublisher {

    /**
     * Enqueue deliveries and block until the broker has acknowledged all of them,
     * so the caller can safely commit its own input afterwards.
     */
    void publish(Collection<Delivery> deliveries);
}
