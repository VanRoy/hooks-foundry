package com.github.vanroy.hooksfoundry.domain.ports;

import com.github.vanroy.hooksfoundry.domain.exceptions.InvalidDestinationException;

/**
 * Decides which URLs webhooks may be sent to. Checked when a subscription is saved and again
 * before each attempt, since a host name can be re-pointed at another address in the meantime.
 */
public interface DestinationPolicy {

    /**
     * @throws InvalidDestinationException when webhooks must not be sent to {@code url}
     */
    void check(String url);
}
