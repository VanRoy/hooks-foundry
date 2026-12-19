package com.github.vanroy.hooksfoundry.endpoints.messaging;

import org.jspecify.annotations.Nullable;

/**
 * The input message can never be processed (e.g. not JSON, wrong envelope): retrying is pointless.
 */
public class UnprocessableInputException extends RuntimeException {

    public UnprocessableInputException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
