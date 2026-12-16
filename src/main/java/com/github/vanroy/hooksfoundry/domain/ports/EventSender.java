package com.github.vanroy.hooksfoundry.domain.ports;

import com.github.vanroy.hooksfoundry.domain.exceptions.DeliveryException;
import com.github.vanroy.hooksfoundry.domain.models.Event;

public interface EventSender {

    /**
     * POST the event to its destination.
     *
     * @return the HTTP status of the (successful) response
     * @throws DeliveryException when the destination did not accept the event
     */
    int send(Event event) throws DeliveryException;
}
