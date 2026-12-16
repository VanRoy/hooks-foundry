package com.github.vanroy.hooksfoundry.domain.exceptions;

import lombok.Getter;
import org.jspecify.annotations.Nullable;

import java.time.Duration;

/**
 * Transient failure (timeout, I/O error, 5xx, 408, 429): the delivery is retried with backoff.
 */
@Getter
public final class RetryableDeliveryException extends DeliveryException {

    /** Delay requested by the destination through a {@code Retry-After} header, if any. */
    private final @Nullable Duration retryAfter;

    public RetryableDeliveryException(String message, @Nullable Integer httpStatus,
                                      @Nullable Duration retryAfter, @Nullable Throwable cause) {
        super(message, httpStatus, cause);
        this.retryAfter = retryAfter;
    }
}
