package com.github.vanroy.hooksfoundry.endpoints.messaging.input;

import com.github.vanroy.hooksfoundry.endpoints.messaging.UnprocessableInputException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CloudEventsBinaryModeTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Test
    void detectsBinaryModeFromTheSpecversionHeader() {
        assertThat(CloudEventsBinaryMode.isBinary(attributes())).isTrue();
        assertThat(CloudEventsBinaryMode.isBinary(Map.of("CE_SPECVERSION", "1.0"))).isTrue();
        assertThat(CloudEventsBinaryMode.isBinary(Map.of("content-type", "application/json"))).isFalse();
    }

    @Test
    void rebuildsAStructuredEventTheDecoderAccepts() {
        Map<String, String> headers = attributes();
        headers.put("content-type", "application/json");

        byte[] structured = CloudEventsBinaryMode.toStructured(headers, bytes("{\"clientId\":\"tenant-01\"}"));

        JsonNode event = MAPPER.readTree(structured);
        assertThat(event.get("specversion").asString()).isEqualTo("1.0");
        assertThat(event.get("type").asString()).isEqualTo("order.created");
        assertThat(event.get("datacontenttype").asString()).isEqualTo("application/json");
        assertThat(event.get("data").get("clientId").asString()).isEqualTo("tenant-01");
        assertThat(InputDecoder.decode(InputFormat.CLOUDEVENTS, structured).nativeId()).isEqualTo("/orders/c-1");
    }

    @Test
    void datacontenttypeAttributeWinsOverContentTypeHeader() {
        Map<String, String> headers = attributes();
        headers.put("ce_datacontenttype", "application/cloudevents-data+json");
        headers.put("content-type", "text/plain");

        JsonNode event = MAPPER.readTree(CloudEventsBinaryMode.toStructured(headers, bytes("{\"a\":1}")));

        assertThat(event.get("datacontenttype").asString()).isEqualTo("application/cloudevents-data+json");
        assertThat(event.get("data").get("a").asInt()).isEqualTo(1);
    }

    @Test
    void textDataBecomesAString() {
        Map<String, String> headers = attributes();
        headers.put("content-type", "text/plain; charset=utf-8");

        JsonNode event = MAPPER.readTree(CloudEventsBinaryMode.toStructured(headers, bytes("hello")));

        assertThat(event.get("data").asString()).isEqualTo("hello");
    }

    @Test
    void otherDataIsBase64Encoded() {
        Map<String, String> headers = attributes();
        headers.put("content-type", "application/octet-stream");
        byte[] value = {1, 2, 3};

        JsonNode event = MAPPER.readTree(CloudEventsBinaryMode.toStructured(headers, value));

        assertThat(event.has("data")).isFalse();
        assertThat(event.get("data_base64").asString()).isEqualTo(Base64.getEncoder().encodeToString(value));
    }

    @Test
    void eventWithoutDataHasNoDataMember() {
        JsonNode event = MAPPER.readTree(CloudEventsBinaryMode.toStructured(attributes(), null));

        assertThat(event.has("data")).isFalse();
        assertThat(event.has("data_base64")).isFalse();
    }

    @Test
    void rejectsInvalidJsonData() {
        assertThatThrownBy(() -> CloudEventsBinaryMode.toStructured(attributes(), bytes("not json")))
                .isInstanceOf(UnprocessableInputException.class);
    }

    @Test
    void missingRequiredAttributeIsRejectedByTheDecoder() {
        Map<String, String> headers = attributes();
        headers.remove("ce_id");

        byte[] structured = CloudEventsBinaryMode.toStructured(headers, bytes("{}"));

        assertThatThrownBy(() -> InputDecoder.decode(InputFormat.CLOUDEVENTS, structured))
                .isInstanceOf(UnprocessableInputException.class);
    }

    private static Map<String, String> attributes() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("ce_specversion", "1.0");
        headers.put("ce_id", "c-1");
        headers.put("ce_source", "/orders");
        headers.put("ce_type", "order.created");
        return headers;
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
