package com.github.vanroy.hooksfoundry.adapters.rules;

import com.github.vanroy.hooksfoundry.domain.models.InputEvent;
import com.github.vanroy.hooksfoundry.domain.models.MatchedRule;
import com.github.vanroy.hooksfoundry.domain.models.Rule;
import com.github.vanroy.hooksfoundry.domain.models.RuleMatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.DefaultResourceLoader;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Keeps the documentation honest: the rules, patterns and payloads it shows are loaded and evaluated here.
 */
class DocumentedRulesTest {

    private static final Path PAGES = Path.of("docs/modules/ROOT/pages/rules");
    private static final Path QUICKSTART = Path.of("examples/quickstart");
    private static final Path AZURE_CONTAINER_APPS = Path.of("examples/azure-container-apps");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path dir;

    @Test
    void quickstartRulesProduceTheDocumentedPayload() throws IOException {
        Collection<Rule> rules = load("file:" + QUICKSTART.toAbsolutePath() + "/config/rules/*.yaml");
        InputEvent event = InputEvent.of(Files.readAllBytes(QUICKSTART.resolve("order-created.json")));

        List<MatchedRule> matched = List.copyOf(new RuleMatcher(rules).evaluate(event));

        assertThat(matched).hasSize(1);
        assertThat(matched.getFirst().getTenantId()).isEqualTo("acme");
        assertThat(matched.getFirst().getEventType()).isEqualTo("order.created");
        assertThat(JSON.readTree(matched.getFirst().transformPayload())).isEqualTo(JSON.readTree("""
                {"type": "order.created", "order_id": "ORD-1001", "total": 42.5,
                 "items": [{"sku": "PASTA-500", "quantity": 2}]}
                """));
    }

    @Test
    void azureContainerAppsRulesMatchAnEventGridEvent() throws IOException {
        Collection<Rule> rules = load("file:" + AZURE_CONTAINER_APPS.toAbsolutePath() + "/rules/*.yaml");
        InputEvent event = InputEvent.of(Files.readAllBytes(AZURE_CONTAINER_APPS.resolve("order-created.json")));

        List<MatchedRule> matched = List.copyOf(new RuleMatcher(rules).evaluate(event));

        assertThat(matched).hasSize(1);
        assertThat(matched.getFirst().getTenantId()).isEqualTo("acme");
        assertThat(JSON.readTree(matched.getFirst().transformPayload())).isEqualTo(JSON.readTree("""
                {"type": "order.created", "order_id": "ORD-1001", "total": 42.5}
                """));
    }

    @Test
    void everyRuleShownInTheDocsIsValid() throws IOException {
        int count = 0;
        for (String page : List.of("index.adoc", "reference.adoc", "patterns.adoc", "examples.adoc")) {
            for (String block : yamlBlocks(Files.readString(PAGES.resolve(page)))) {
                if (block.contains("tenantIdPath:") && !block.contains("include::")) {
                    // One file at a time: pages reuse rule ids across examples
                    Path file = dir.resolve(page + "-" + count++ + ".yaml");
                    Files.writeString(file, block);
                    assertThat(load("file:" + file)).as(page + ":\n" + block).isNotEmpty();
                }
            }
        }
        assertThat(count).isGreaterThanOrEqualTo(8);
    }

    @Test
    void patternTableMatchesWhatItClaims() throws IOException {
        String page = Files.readString(PAGES.resolve("patterns.adoc"));
        String event = sourceBlocks(page, "json").get(1); // The event the operators table is tested against
        Matcher rows = Pattern.compile("\\|`(\\{.*})`\\n\\|(yes|no)").matcher(page);

        int count = 0;
        while (rows.find()) {
            String pattern = rows.group(1).replace("\\<", "<");
            Rule rule = Rule.builder().key("row-" + count++).pattern(pattern).eventType("t").tenantIdPath("$.data.customerId").build();
            boolean matches = !new RuleMatcher(List.of(rule)).evaluate(InputEvent.of(event.getBytes())).isEmpty();
            assertThat(matches).as(pattern).isEqualTo(rows.group(2).equals("yes"));
        }
        assertThat(count).isGreaterThanOrEqualTo(15);
    }

    private static List<String> yamlBlocks(String page) {
        return sourceBlocks(page, "yaml");
    }

    private static List<String> sourceBlocks(String page, String language) {
        List<String> blocks = new ArrayList<>();
        Matcher matcher = Pattern.compile("\\[source," + language + "[^\\]]*\\]\\n(?:\\.[^\\n]*\\n)?----\\n(.*?)\\n----", Pattern.DOTALL)
                .matcher(page);
        while (matcher.find()) {
            blocks.add(matcher.group(1));
        }
        return blocks;
    }

    private static Collection<Rule> load(String location) {
        RulesProperties properties = new RulesProperties();
        properties.setLocations(List.of(location));
        return new RuleFileRepository(new DefaultResourceLoader(), properties).findAll();
    }
}
