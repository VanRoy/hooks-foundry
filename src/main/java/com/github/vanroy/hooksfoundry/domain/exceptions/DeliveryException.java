package com.github.vanroy.hooksfoundry.domain.exceptions;

import lombok.Getter;
import org.jspecify.annotations.Nullable;

/**
 * A webhook delivery attempt failed. Subclasses tell the retry machinery whether
 * another attempt can succeed.
 */
@Getter
public abstract sealed class DeliveryException extends RuntimeException
        permits RetryableDeliveryException, NonRetryableDeliveryException {

    /** HTTP status returned by the destination, or {@code null} when no response was received. */
    private final @Nullable Integer httpStatus;

    protected DeliveryException(String message, @Nullable Integer httpStatus, @Nullable Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
    }
}
