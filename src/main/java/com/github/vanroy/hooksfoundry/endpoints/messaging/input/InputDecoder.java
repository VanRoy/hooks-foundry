package com.github.vanroy.hooksfoundry.endpoints.messaging.input;

import com.github.vanroy.hooksfoundry.endpoints.messaging.UnprocessableInputException;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

/**
 * Unwraps the envelope of an input message according to the connector's {@link InputFormat}.
 */
public final class InputDecoder {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private InputDecoder() {
    }

    /**
     * @throws UnprocessableInputException when the message does not match the format: retrying is pointless
     */
    public static DecodedInput decode(InputFormat format, byte @Nullable [] body) {
        if (body == null || body.length == 0) {
            throw new UnprocessableInputException("Empty message body", null);
        }
        return switch (format) {
            case RAW -> new DecodedInput(body, null);
            case SNS -> decodeSns(body);
            case EVENTBRIDGE -> decodeEventBridge(body);
            case CLOUDEVENTS -> decodeCloudEvent(body);
            case EVENTGRID -> decodeEventGrid(body);
        };
    }

    private static DecodedInput decodeSns(byte[] body) {
        JsonNode json = parse(body, "SNS notification");
        // Raw message delivery enabled on the subscription: the body is the event itself
        if (!json.isObject() || !"Notification".equals(text(json, "Type")) || !json.has("Message")) {
            return new DecodedInput(body, null);
        }
        String message = text(json, "Message");
        if (message == null) {
            throw new UnprocessableInputException("SNS notification without a text Message", null);
        }
        return new DecodedInput(message.getBytes(StandardCharsets.UTF_8), text(json, "MessageId"));
    }

    private static DecodedInput decodeEventBridge(byte[] body) {
        JsonNode json = parse(body, "EventBridge event");
        String id = text(json, "id");
        if (id == null || !json.has("detail") || text(json, "source") == null) {
            throw new UnprocessableInputException("Not an EventBridge event (id, source and detail are required)", null);
        }
        return new DecodedInput(body, id);
    }

    private static DecodedInput decodeCloudEvent(byte[] body) {
        JsonNode json = parse(body, "CloudEvent");
        String id = text(json, "id");
        String source = text(json, "source");
        if (text(json, "specversion") == null || id == null || source == null) {
            throw new UnprocessableInputException(
                    "Not a structured CloudEvent (specversion, id and source are required)", null);
        }
        // CloudEvents ids are unique per source only
        return new DecodedInput(body, source + "/" + id);
    }

    private static DecodedInput decodeEventGrid(byte[] body) {
        JsonNode json = parse(body, "Event Grid event");
        String id = text(json, "id");
        if (id == null || text(json, "eventType") == null || text(json, "subject") == null || !json.has("data")) {
            throw new UnprocessableInputException(
                    "Not an Event Grid event (id, eventType, subject and data are required)", null);
        }
        // Event Grid ids are unique per topic only; the topic is missing on events published to a domain topic's input
        String topic = text(json, "topic");
        return new DecodedInput(body, topic == null ? id : topic + "/" + id);
    }

    private static JsonNode parse(byte[] body, String what) {
        try {
            JsonNode json = MAPPER.readTree(body);
            if (json == null || !json.isObject()) {
                throw new UnprocessableInputException(what + " must be a JSON object", null);
            }
            return json;
        } catch (JacksonException e) {
            throw new UnprocessableInputException(what + " is not valid JSON: " + e.getOriginalMessage(), e);
        }
    }

    private static @Nullable String text(JsonNode json, String field) {
        JsonNode value = json.get(field);
        return value != null && value.isString() ? value.asString() : null;
    }
}
