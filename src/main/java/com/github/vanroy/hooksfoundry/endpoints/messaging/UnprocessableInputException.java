package com.github.vanroy.hooksfoundry.endpoints.messaging;

/**
 * The input record can never be processed (e.g. not JSON): retrying is pointless.
 */
public class UnprocessableInputException extends RuntimeException {

    public UnprocessableInputException(String message, Throwable cause) {
        super(message, cause);
    }
}
