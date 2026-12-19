package com.github.vanroy.hooksfoundry.domain.models;

import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.PathNotFoundException;
import lombok.Builder;
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Value
public class Rule {

    /** Derived from {@link #key}: stable across restarts and file moves, event ids are derived from it. */
    UUID id;

    /** Unique, human-readable rule identifier (the {@code id} field of a rule file). */
    String key;

    @Nullable
    String description;

    String pattern;

    @Nullable
    String eventType;
    @Nullable
    JsonPath eventTypePath;

    JsonPath tenantIdPath;

    @Nullable
    Transformer transformer;

    /**
     * @throws IllegalArgumentException when the rule is incomplete or one of its JsonPath expressions is invalid
     */
    @Builder
    public Rule(String key, @Nullable String description, String pattern, @Nullable String eventType,
                @Nullable String eventTypePath, String tenantIdPath, @Nullable Transformer transformer) {
        if (!StringUtils.hasText(key)) {
            throw new IllegalArgumentException("'id' is required");
        }
        if (!StringUtils.hasText(pattern)) {
            throw new IllegalArgumentException("'pattern' is required");
        }
        if (!StringUtils.hasText(tenantIdPath)) {
            throw new IllegalArgumentException("'tenantIdPath' is required");
        }
        if (!StringUtils.hasText(eventType) && !StringUtils.hasText(eventTypePath)) {
            throw new IllegalArgumentException("one of 'eventType' or 'eventTypePath' is required");
        }
        this.id = UUID.nameUUIDFromBytes(("rule:" + key).getBytes(StandardCharsets.UTF_8));
        this.key = key;
        this.description = description;
        this.pattern = pattern;
        this.eventType = StringUtils.hasText(eventType) ? eventType : null;
        this.eventTypePath = this.eventType != null || eventTypePath == null ? null : compile("eventTypePath", eventTypePath);
        this.tenantIdPath = compile("tenantIdPath", tenantIdPath);
        this.transformer = transformer;
    }

    /**
     * @param predefinedVariables variables already rendered as JSON values (e.g. {@code hf.event.type})
     */
    public String transformPayload(Map<String, String> predefinedVariables, InputEvent inputEvent) {
        if (this.transformer == null) {
            return inputEvent.asString();
        }
        return this.transformer.transform(predefinedVariables, inputEvent);
    }

    public String tenantIdOf(InputEvent event) {
        return event.readPath(this.tenantIdPath, String.class);
    }

    public String eventTypeOf(InputEvent event) {
        if (this.eventType != null) {
            return this.eventType;
        }
        if (this.eventTypePath == null) {
            throw new IllegalStateException("eventTypePath is required when no eventType is configured");
        }
        return event.readPath(this.eventTypePath, String.class);
    }

    private static JsonPath compile(String field, String path) {
        try {
            return JsonPath.compile(path);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("invalid JsonPath in '" + field + "' (" + path + "): " + e.getMessage(), e);
        }
    }

    /**
     * Renders a JSON template: every {@code <name>} placeholder is replaced by the JSON value of the variable
     * (strings come quoted, objects and arrays as JSON). Unknown variables and paths missing from the event
     * render as {@code null}.
     */
    public static class Transformer {

        private static final Pattern VAR_EXP = Pattern.compile("<([\\w.-]+)>");

        private final Map<String, JsonPath> variables;
        private final String template;

        /**
         * @throws IllegalArgumentException when the template is missing or a variable path is invalid
         */
        @Builder
        private Transformer(@Nullable Map<String, String> variables, String template) {
            if (!StringUtils.hasText(template)) {
                throw new IllegalArgumentException("'transformer.template' is required");
            }
            this.variables = compileVariables(variables);
            this.template = template;
        }

        public String transform(Map<String, String> predefinedVariables, InputEvent inputEvent) {
            Map<String, String> resolved = new HashMap<>(this.resolveVariables(inputEvent));
            resolved.putAll(predefinedVariables);

            Matcher matcher = VAR_EXP.matcher(this.template);
            StringBuilder result = new StringBuilder();
            while (matcher.find()) {
                String value = resolved.getOrDefault(matcher.group(1), "null");
                matcher.appendReplacement(result, Matcher.quoteReplacement(value));
            }
            matcher.appendTail(result);
            return result.toString();
        }

        private static Map<String, JsonPath> compileVariables(@Nullable Map<String, String> variables) {
            if (variables == null) {
                return Collections.emptyMap();
            }
            Map<String, JsonPath> compiled = new LinkedHashMap<>();
            variables.forEach((name, path) -> compiled.put(name, compile("transformer.variables." + name, path)));
            return compiled;
        }

        private Map<String, String> resolveVariables(InputEvent inputEvent) {
            Map<String, String> values = new HashMap<>();
            this.variables.forEach((name, path) -> {
                try {
                    Object value = inputEvent.readPath(path);
                    values.put(name, value == null ? "null" : value.toString());
                } catch (PathNotFoundException e) {
                    values.put(name, "null");
                }
            });
            return values;
        }
    }
}
