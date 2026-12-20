package com.github.vanroy.hooksfoundry.domain.exceptions;

/**
 * A webhook destination is not allowed: malformed URL, unsupported scheme, or a host on a
 * private, loopback or link-local network (SSRF protection).
 */
public class InvalidDestinationException extends IllegalArgumentException {

    public InvalidDestinationException(String message) {
        super(message);
    }
}
