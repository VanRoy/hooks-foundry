package com.github.vanroy.hooksfoundry.endpoints.messaging.input;

import com.github.vanroy.hooksfoundry.endpoints.messaging.UnprocessableInputException;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;

/**
 * CloudEvents in binary content mode (Kafka protocol binding): attributes travel in {@code ce_*}
 * headers and the message value is the event {@code data}. The event is rebuilt in structured
 * JSON mode, so rules and event ids are the same whichever mode the producer used.
 */
public final class CloudEventsBinaryMode {

    static final String ATTRIBUTE_PREFIX = "ce_";
    static final String SPECVERSION_HEADER = ATTRIBUTE_PREFIX + "specversion";
    static final String CONTENT_TYPE_HEADER = "content-type";

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private CloudEventsBinaryMode() {
    }

    /**
     * @param headers message headers, names compared case-insensitively
     */
    public static boolean isBinary(Map<String, String> headers) {
        return headers.keySet().stream().anyMatch(SPECVERSION_HEADER::equalsIgnoreCase);
    }

    /**
     * @return the event in structured JSON mode
     * @throws UnprocessableInputException when the value doesn't match its declared JSON content type
     */
    public static byte[] toStructured(Map<String, String> headers, byte @Nullable [] value) {
        ObjectNode event = MAPPER.createObjectNode();
        String contentType = null;
        for (Map.Entry<String, String> header : headers.entrySet()) {
            String name = header.getKey().toLowerCase(Locale.ROOT);
            if (name.startsWith(ATTRIBUTE_PREFIX) && name.length() > ATTRIBUTE_PREFIX.length()) {
                event.put(name.substring(ATTRIBUTE_PREFIX.length()), header.getValue());
            } else if (name.equals(CONTENT_TYPE_HEADER)) {
                contentType = header.getValue();
            }
        }
        if (contentType != null && !event.has("datacontenttype")) {
            event.put("datacontenttype", contentType);
        }
        if (value != null && value.length > 0) {
            String dataContentType = event.has("datacontenttype") ? event.get("datacontenttype").asString() : null;
            putData(event, dataContentType, value);
        }
        return MAPPER.writeValueAsBytes(event);
    }

    private static void putData(ObjectNode event, @Nullable String contentType, byte[] value) {
        String mediaType = contentType == null ? null
                : contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (mediaType == null || mediaType.equals("application/json") || mediaType.endsWith("+json")) {
            try {
                event.set("data", MAPPER.readTree(value));
            } catch (JacksonException e) {
                throw new UnprocessableInputException(
                        "CloudEvent data is not valid JSON: " + e.getOriginalMessage(), e);
            }
        } else if (mediaType.startsWith("text/")) {
            event.put("data", new String(value, StandardCharsets.UTF_8));
        } else {
            event.put("data_base64", Base64.getEncoder().encodeToString(value));
        }
    }
}
