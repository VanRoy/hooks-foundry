package com.github.vanroy.hooksfoundry.adapters.rules;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Where rule files are read from. Rules are loaded and validated once, at startup.
 */
@Data
@ConfigurationProperties("hooks-foundry.rules")
public class RulesProperties {

    /**
     * Spring resource locations of the rule files, glob patterns allowed
     * (e.g. {@code file:/etc/hooks-foundry/rules/*.yaml}, {@code classpath*:rules/*.yaml}).
     * A file may hold several rules as YAML documents separated by {@code ---}.
     */
    List<String> locations = new ArrayList<>(List.of("classpath*:rules/*.yaml", "classpath*:rules/*.yml"));
}
