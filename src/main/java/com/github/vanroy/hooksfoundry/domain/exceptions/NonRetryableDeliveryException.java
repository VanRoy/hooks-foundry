package com.github.vanroy.hooksfoundry.domain.exceptions;

import org.jspecify.annotations.Nullable;

/**
 * Permanent failure (most 4xx, redirects, invalid destination): retrying cannot help,
 * so the delivery goes straight to the dead-letter topic.
 */
public final class NonRetryableDeliveryException extends DeliveryException {

    public NonRetryableDeliveryException(String message, @Nullable Integer httpStatus, @Nullable Throwable cause) {
        super(message, httpStatus, cause);
    }
}
