package com.github.vanroy.hooksfoundry.adapters.rules;

import lombok.Data;
import org.jspecify.annotations.NullUnmarked;

import java.util.HashMap;

@Data
@NullUnmarked
public class RuleEntity {

    private String pattern;

    private String eventType;
    private String eventTypePath;

    private String tenantIdPath;

    private Transformer transformer;

    @Data
    @NullUnmarked
    public static class Transformer {
        private HashMap<String, String> variables;
        private String template;
    }
}
