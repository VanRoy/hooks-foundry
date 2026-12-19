package com.github.vanroy.hooksfoundry.adapters.rules;

import com.github.vanroy.hooksfoundry.domain.models.Rule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.DefaultResourceLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RuleFileRepositoryTest {

    private static final String VALID = """
            id: %s
            pattern: '{"type": ["order.created"]}'
            eventTypePath: $.type
            tenantIdPath: $.data.clientId
            """;

    @TempDir
    Path dir;

    @Test
    void loadsSeveralRulesFromOneMultiDocumentFile() throws IOException {
        write("orders.yaml", VALID.formatted("a") + "---\n" + VALID.formatted("b") + "---\n");

        assertThat(load().stream().map(Rule::getKey)).containsExactly("a", "b");
    }

    @Test
    void loadsEveryFileMatchedByTheLocationsInNameOrder() throws IOException {
        write("2-shipping.yml", VALID.formatted("shipping"));
        write("1-orders.yaml", VALID.formatted("orders"));
        write("ignored.txt", VALID.formatted("ignored"));

        Collection<Rule> rules = load("file:" + dir + "/*.yaml", "file:" + dir + "/*.yml");

        assertThat(rules.stream().map(Rule::getKey)).containsExactly("orders", "shipping");
    }

    @Test
    void ruleIdsAreDerivedFromTheRuleIdNotTheFile() throws IOException {
        write("a.yaml", VALID.formatted("orders"));
        var first = load().iterator().next().getId();
        Files.delete(dir.resolve("a.yaml"));
        write("b.yaml", VALID.formatted("orders"));

        assertThat(load().iterator().next().getId()).isEqualTo(first);
    }

    @Test
    void noRuleIsNotAnError() {
        assertThat(load()).isEmpty();
    }

    @Test
    void failsOnDuplicateIds() throws IOException {
        write("a.yaml", VALID.formatted("orders"));
        write("b.yaml", VALID.formatted("orders"));

        assertThatThrownBy(this::load)
                .isInstanceOf(RuleFileRepository.InvalidRuleException.class)
                .hasMessageContaining("b.yaml (document 0)")
                .hasMessageContaining("duplicate rule id 'orders'")
                .hasMessageContaining("a.yaml");
    }

    @Test
    void failsOnInvalidPatternWithTheFileName() throws IOException {
        write("bad.yaml", VALID.formatted("ok") + "---\n" + """
                id: bad
                pattern: '{"type": "order.created"}'
                eventType: order.created
                tenantIdPath: $.data.clientId
                """);

        assertThatThrownBy(this::load)
                .isInstanceOf(RuleFileRepository.InvalidRuleException.class)
                .hasMessageContaining("bad.yaml (document 1)")
                .hasMessageContaining("invalid 'pattern'");
    }

    @Test
    void failsOnMissingFields() throws IOException {
        write("bad.yaml", """
                id: no-tenant
                pattern: '{"type": ["order.created"]}'
                eventType: order.created
                """);

        assertThatThrownBy(this::load).hasMessageContaining("'tenantIdPath' is required");
    }

    @Test
    void failsOnMissingEventType() throws IOException {
        write("bad.yaml", """
                id: no-type
                pattern: '{"type": ["order.created"]}'
                tenantIdPath: $.data.clientId
                """);

        assertThatThrownBy(this::load).hasMessageContaining("one of 'eventType' or 'eventTypePath' is required");
    }

    @Test
    void failsOnUnknownField() throws IOException {
        write("bad.yaml", VALID.formatted("typo") + "tenantIdpath: $.oops\n");

        assertThatThrownBy(this::load)
                .hasMessageContaining("bad.yaml")
                .hasMessageContaining("tenantIdpath");
    }

    @Test
    void failsOnInvalidJsonPath() throws IOException {
        write("bad.yaml", """
                id: bad-path
                pattern: '{"type": ["order.created"]}'
                eventType: order.created
                tenantIdPath: "$.a."
                """);

        assertThatThrownBy(this::load).hasMessageContaining("invalid JsonPath in 'tenantIdPath'");
    }

    private Collection<Rule> load() {
        return load("file:" + dir + "/*.yaml");
    }

    private Collection<Rule> load(String... locations) {
        RulesProperties properties = new RulesProperties();
        properties.setLocations(List.of(locations));
        return new RuleFileRepository(new DefaultResourceLoader(), properties).findAll();
    }

    private void write(String name, String content) throws IOException {
        Files.writeString(dir.resolve(name), content);
    }
}
