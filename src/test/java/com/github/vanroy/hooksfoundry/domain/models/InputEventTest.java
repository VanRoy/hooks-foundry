package com.github.vanroy.hooksfoundry.domain.models;

import com.fasterxml.jackson.databind.JsonNode;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.PathNotFoundException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class InputEventTest {

    @Test
    void createsInputEventFromString() throws IOException {
        byte[] data = "{\"type\":\"user.created\",\"id\":\"123\"}".getBytes(StandardCharsets.UTF_8);
        InputEvent inputEvent = InputEvent.of(data);

        assertThat(inputEvent.asString()).isEqualTo("{\"type\":\"user.created\",\"id\":\"123\"}");
        assertThat(inputEvent.asJsonNode()).isNotNull();
    }

    @Test
    void readsJsonNodeCorrectly() throws IOException {
        byte[] data = "{\"name\":\"John\",\"age\":30}".getBytes(StandardCharsets.UTF_8);
        InputEvent inputEvent = InputEvent.of(data);

        JsonNode node = inputEvent.asJsonNode();
        assertThat(node.get("name").asText()).isEqualTo("John");
        assertThat(node.get("age").asInt()).isEqualTo(30);
    }

    @Test
    void readsSinglePathValue() throws IOException {
        byte[] data = "{\"user\":{\"name\":\"Alice\"}}".getBytes(StandardCharsets.UTF_8);
        InputEvent inputEvent = InputEvent.of(data);

        String name = inputEvent.readPath(JsonPath.compile("$.user.name"), String.class);
        assertThat(name).isEqualTo("Alice");
    }

    @Test
    void readsComplexPathValue() throws IOException {
        byte[] data = "{\"data\":{\"items\":[{\"id\":1},{\"id\":2}]}}".getBytes(StandardCharsets.UTF_8);
        InputEvent inputEvent = InputEvent.of(data);

        JsonNode items = inputEvent.readPath(JsonPath.compile("$.data.items"));
        assertThat(items.isArray()).isTrue();
        assertThat(items.size()).isEqualTo(2);
    }

    @Test
    void throwsExceptionForInvalidJson() {
        byte[] data = "{invalid json}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> InputEvent.of(data))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("Unexpected character");
    }

    @Test
    void convertsToCorrectStringRepresentation() throws IOException {
        String original = "{\"test\":\"value\",\"number\":42}";
        byte[] data = original.getBytes(StandardCharsets.UTF_8);
        InputEvent inputEvent = InputEvent.of(data);

        assertThat(inputEvent.asString()).isEqualTo(original);
    }

     @Test
    void readsEmptyObject() throws IOException {
        byte[] data = "{}".getBytes(StandardCharsets.UTF_8);
        InputEvent inputEvent = InputEvent.of(data);

        assertThat(inputEvent.asJsonNode().isEmpty()).isTrue();
        assertThatExceptionOfType(com.jayway.jsonpath.PathNotFoundException.class)
                 .isThrownBy(() -> inputEvent.readPath(JsonPath.compile("$.nonexistent"), String.class));
      }

    @Test
    void readsEmptyArray() throws IOException {
        byte[] data = "[]".getBytes(StandardCharsets.UTF_8);
        InputEvent inputEvent = InputEvent.of(data);

        assertThat(inputEvent.asJsonNode().isArray()).isTrue();
        assertThat(inputEvent.asJsonNode().isEmpty()).isTrue();
    }

    @Test
    void parsesNestedJsonPath() throws IOException {
        String json = "{\"event\":\"user.login\",\"user\":{\"profile\":{\"email\":\"test@example.com\"}}}";
        byte[] data = json.getBytes(StandardCharsets.UTF_8);
        InputEvent inputEvent = InputEvent.of(data);

        String eventName = inputEvent.readPath(JsonPath.compile("$.event"), String.class);
        assertThat(eventName).isEqualTo("user.login");
        
        String email = inputEvent.readPath(JsonPath.compile("$.user.profile.email"), String.class);
        assertThat(email).isEqualTo("test@example.com");
    }
}
