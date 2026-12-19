package com.github.vanroy.hooksfoundry.adapters.rules;

import com.github.vanroy.hooksfoundry.domain.models.Rule;
import com.github.vanroy.hooksfoundry.domain.ports.RuleRepository;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternUtils;
import org.springframework.stereotype.Repository;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import software.amazon.event.ruler.JsonRuleCompiler;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Reads the rules from the files matched by {@code hooks-foundry.rules.locations}. A file holds one rule per
 * YAML document ({@code ---} separated). Any invalid rule fails the startup, with the file and the document
 * index in the message. Documents are read as plain maps (no reflective binding), which keeps unknown or
 * misspelled fields detectable and the native image free of reflection hints.
 */
@Slf4j
@Repository
@EnableConfigurationProperties(RulesProperties.class)
public class RuleFileRepository implements RuleRepository {

    private static final Set<String> RULE_FIELDS =
            Set.of("id", "description", "pattern", "eventType", "eventTypePath", "tenantIdPath", "transformer");
    private static final Set<String> TRANSFORMER_FIELDS = Set.of("variables", "template");

    private final ResourcePatternResolver resourceResolver;
    private final RulesProperties properties;

    public RuleFileRepository(ResourceLoader resourceLoader, RulesProperties properties) {
        this.resourceResolver = ResourcePatternUtils.getResourcePatternResolver(resourceLoader);
        this.properties = properties;
    }

    @Override
    public Collection<Rule> findAll() {
        // Keyed by rule id: duplicates are reported with both origins
        Map<String, String> origins = new HashMap<>();
        List<Rule> rules = new ArrayList<>();

        for (Resource resource : resolveFiles()) {
            String file = describe(resource);
            List<@Nullable Object> documents = loadDocuments(resource, file);
            for (int index = 0; index < documents.size(); index++) {
                Object document = documents.get(index);
                if (document == null) {
                    continue; // Empty document, e.g. after a trailing "---"
                }
                String origin = file + " (document " + index + ")";
                Rule rule = toRule(document, origin);
                String previous = origins.putIfAbsent(rule.getKey(), origin);
                if (previous != null) {
                    throw new InvalidRuleException(origin, "duplicate rule id '" + rule.getKey() + "', already defined in " + previous);
                }
                rules.add(rule);
            }
        }

        if (rules.isEmpty()) {
            log.warn("No rule loaded from {}: no event will be delivered", properties.getLocations());
        } else {
            log.info("Loaded {} rule(s): {}", rules.size(), rules.stream().map(Rule::getKey).toList());
        }
        return rules;
    }

    private List<Resource> resolveFiles() {
        // A file matched by several locations is read once; files are read in a stable order
        Map<String, Resource> files = new LinkedHashMap<>();
        for (String location : properties.getLocations()) {
            Resource[] resources;
            try {
                resources = resourceResolver.getResources(location);
            } catch (IOException e) {
                throw new IllegalStateException("Cannot resolve rule location '" + location + "': " + e.getMessage(), e);
            }
            List<Resource> matched = new ArrayList<>(List.of(resources));
            matched.sort(Comparator.comparing(RuleFileRepository::describe));
            for (Resource resource : matched) {
                if (resource.isReadable()) {
                    files.putIfAbsent(describe(resource), resource);
                }
            }
        }
        return new ArrayList<>(files.values());
    }

    private static List<@Nullable Object> loadDocuments(Resource resource, String file) {
        Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
        try (InputStream input = resource.getInputStream()) {
            List<@Nullable Object> documents = new ArrayList<>();
            yaml.loadAll(input).forEach(documents::add);
            return documents;
        } catch (IOException | RuntimeException e) {
            throw new InvalidRuleException(file, "not a valid YAML file: " + e.getMessage(), e);
        }
    }

    private static Rule toRule(Object document, String origin) {
        try {
            Map<String, Object> fields = asMap(document, "a rule");
            checkFields(fields, RULE_FIELDS, "");

            String pattern = string(fields, "pattern");
            if (pattern != null) {
                String error = JsonRuleCompiler.check(pattern);
                if (error != null) {
                    throw new IllegalArgumentException("invalid 'pattern': " + error);
                }
            }

            return Rule.builder()
                    .key(string(fields, "id"))
                    .description(string(fields, "description"))
                    .pattern(pattern)
                    .tenantIdPath(string(fields, "tenantIdPath"))
                    .eventType(string(fields, "eventType"))
                    .eventTypePath(string(fields, "eventTypePath"))
                    .transformer(toTransformer(fields.get("transformer")))
                    .build();
        } catch (IllegalArgumentException e) {
            throw new InvalidRuleException(origin, e.getMessage(), e);
        }
    }

    private static Rule.@Nullable Transformer toTransformer(@Nullable Object value) {
        if (value == null) {
            return null;
        }
        Map<String, Object> fields = asMap(value, "'transformer'");
        checkFields(fields, TRANSFORMER_FIELDS, "transformer.");

        Map<String, String> variables = new LinkedHashMap<>();
        Object rawVariables = fields.get("variables");
        if (rawVariables != null) {
            asMap(rawVariables, "'transformer.variables'").forEach((name, path) -> {
                if (!(path instanceof String jsonPath)) {
                    throw new IllegalArgumentException("'transformer.variables." + name + "' must be a JsonPath string");
                }
                variables.put(name, jsonPath);
            });
        }
        return Rule.Transformer.builder()
                .variables(variables)
                .template(string(fields, "template"))
                .build();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value, String what) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(what + " must be a mapping of fields");
        }
        for (Object key : map.keySet()) {
            if (!(key instanceof String)) {
                throw new IllegalArgumentException(what + " has a non-text key: " + key);
            }
        }
        return (Map<String, Object>) map;
    }

    private static void checkFields(Map<String, Object> fields, Set<String> known, String prefix) {
        for (String field : fields.keySet()) {
            if (!known.contains(field)) {
                throw new IllegalArgumentException("unknown field '" + prefix + field + "' (expected one of "
                        + new TreeSet<>(known) + ")");
            }
        }
    }

    /** Scalars are accepted as text (e.g. {@code eventType: 2024} or {@code id: 42}). */
    @SuppressWarnings("NullAway") // Rule's builder validates the required fields with a clear message
    private static String string(Map<String, Object> fields, String name) {
        Object value = fields.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Map || value instanceof Collection) {
            throw new IllegalArgumentException("'" + name + "' must be text, not a "
                    + (value instanceof Map ? "mapping" : "list") + " (use a |- block for JSON)");
        }
        return value.toString();
    }

    private static String describe(Resource resource) {
        try {
            return resource.getURL().toString();
        } catch (IOException e) {
            return resource.getDescription();
        }
    }

    /** A rule file that cannot be loaded. */
    public static class InvalidRuleException extends IllegalStateException {
        InvalidRuleException(String origin, @Nullable String message, Throwable cause) {
            super("Invalid rule in " + origin + ": " + message, cause);
        }

        InvalidRuleException(String origin, @Nullable String message) {
            super("Invalid rule in " + origin + ": " + message);
        }
    }
}
