package com.github.vanroy.hooksfoundry.endpoints.messaging.input;

import org.jspecify.annotations.Nullable;

/**
 * @param payload  the JSON document the rules are evaluated on
 * @param nativeId identifier the producer gave the event (EventBridge {@code id}, CloudEvents
 *                 {@code source/id}, SNS {@code MessageId}), identical across redeliveries
 */
public record DecodedInput(byte[] payload, @Nullable String nativeId) {
}
