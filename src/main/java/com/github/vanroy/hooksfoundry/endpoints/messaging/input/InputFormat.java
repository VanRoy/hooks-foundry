package com.github.vanroy.hooksfoundry.endpoints.messaging.input;

/**
 * Envelope of the messages read by a connector. It decides what the rules are evaluated on and
 * which identifier makes event ids stable across redeliveries.
 */
public enum InputFormat {
    /** The message body is the event, as is. */
    RAW,
    /** Amazon SNS notification (SNS to SQS without raw message delivery): the event is its {@code Message}. */
    SNS,
    /** Amazon EventBridge event: rules match the whole envelope ({@code source}, {@code detail-type}, {@code detail}). */
    EVENTBRIDGE,
    /** CloudEvents in structured JSON mode: rules match the whole envelope ({@code type}, {@code source}, {@code data}). */
    CLOUDEVENTS,
    /** Azure Event Grid event (Event Grid schema): rules match the whole envelope ({@code eventType}, {@code subject}, {@code data}). */
    EVENTGRID
}
