package com.github.vanroy.hooksfoundry.domain.models;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RuleTest {

    private static InputEvent event(String json) throws IOException {
        return InputEvent.of(json.getBytes(StandardCharsets.UTF_8));
    }

    private static Rule rule(Map<String, String> variables, String template) {
        return Rule.builder()
                .key("test")
                .pattern("{\"type\": [\"order.created\"]}")
                .eventTypePath("$.type")
                .tenantIdPath("$.tenant")
                .transformer(Rule.Transformer.builder().variables(variables).template(template).build())
                .build();
    }

    @Test
    void rendersVariablesAsJsonValues() throws IOException {
        var rule = rule(Map.of("id", "$.data.id", "name", "$.data.name", "tags", "$.data.tags"),
                "{\"id\": <id>, \"name\": <name>, \"tags\": <tags>}");

        String payload = rule.transformPayload(Map.of(),
                event("{\"data\": {\"id\": 42, \"name\": \"Pasta\", \"tags\": [\"a\"]}}"));

        assertThat(payload).isEqualTo("{\"id\": 42, \"name\": \"Pasta\", \"tags\": [\"a\"]}");
    }

    @Test
    void missingPathsAndUnknownVariablesRenderNull() throws IOException {
        var rule = rule(Map.of("missing", "$.data.nope"), "{\"a\": <missing>, \"b\": <unknown>}");

        assertThat(rule.transformPayload(Map.of(), event("{\"data\": {}}")))
                .isEqualTo("{\"a\": null, \"b\": null}");
    }

    @Test
    void valuesWithRegexReplacementCharactersAreInsertedVerbatim() throws IOException {
        var rule = rule(Map.of("price", "$.price"), "{\"price\": <price>}");

        assertThat(rule.transformPayload(Map.of(), event("{\"price\": \"$1.00 \\\\ each\"}")))
                .isEqualTo("{\"price\": \"$1.00 \\\\ each\"}");
    }

    @Test
    void predefinedVariablesAreAvailable() throws IOException {
        var rule = rule(Map.of(), "{\"type\": <hf.event.type>, \"original\": <hf.event>}");
        var input = event("{\"type\":\"order.created\",\"tenant\":\"t1\"}");

        var matched = new RuleMatcher(List.of(rule)).evaluate(input).iterator().next();

        assertThat(matched.transformPayload())
                .isEqualTo("{\"type\": \"order.created\", \"original\": {\"type\":\"order.created\",\"tenant\":\"t1\"}}");
    }

    @Test
    void withoutTransformerThePayloadIsTheInputEvent() throws IOException {
        var rule = Rule.builder().key("passthrough").pattern("{\"tenant\": [{\"exists\": true}]}").eventType("any").tenantIdPath("$.tenant").build();

        assertThat(rule.transformPayload(Map.of(), event("{\"tenant\":\"t1\"}"))).isEqualTo("{\"tenant\":\"t1\"}");
    }

    @Test
    void documentedJsonPathFormsRender() throws IOException {
        var rule = rule(Map.of("skus", "$.data.items[*].sku", "count", "$.data.items.length()",
                        "first", "$.data.items[0].sku", "odd", "$['data']['order-id']"),
                "{\"skus\": <skus>, \"count\": <count>, \"first\": <first>, \"odd\": <odd>}");

        String payload = rule.transformPayload(Map.of(), event(
                "{\"data\": {\"order-id\": \"X\", \"items\": [{\"sku\": \"A\"}, {\"sku\": \"B\"}]}}"));

        assertThat(payload).isEqualTo("{\"skus\": [\"A\",\"B\"], \"count\": 2, \"first\": \"A\", \"odd\": \"X\"}");
    }
}
