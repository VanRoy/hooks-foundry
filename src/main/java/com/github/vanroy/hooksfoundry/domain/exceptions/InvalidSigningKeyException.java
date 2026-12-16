package com.github.vanroy.hooksfoundry.domain.exceptions;

/**
 * A signing key does not follow the Standard Webhooks serialization
 * ({@code whsec_} / {@code whsk_} / {@code whpk_} + base64 of a key of the right size).
 */
public class InvalidSigningKeyException extends IllegalArgumentException {

    public InvalidSigningKeyException(String message) {
        super(message);
    }
}
