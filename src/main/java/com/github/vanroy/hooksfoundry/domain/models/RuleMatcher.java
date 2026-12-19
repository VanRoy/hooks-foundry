package com.github.vanroy.hooksfoundry.domain.models;

import software.amazon.event.ruler.GenericMachine;

import java.io.IOException;
import java.util.Collection;

public class RuleMatcher {

    private final GenericMachine<Rule> eventMachine = GenericMachine.<Rule>builder().build();

    /**
     * @throws IllegalArgumentException when a rule pattern is not a valid Event Ruler pattern
     */
    public RuleMatcher(Collection<Rule> rules) {
        rules.forEach(this::addRule);
    }

    private void addRule(Rule rule) {
        try {
            this.eventMachine.addRule(rule, rule.getPattern());
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("Invalid pattern for rule '" + rule.getKey() + "': " + e.getMessage(), e);
        }
    }

    public Collection<MatchedRule> evaluate(InputEvent event) {
        return this.eventMachine
                .rulesForJSONEvent(event.asJsonNode())
                .stream().map(r -> this.toMatchedRule(r, event))
                .toList();
    }

    private MatchedRule toMatchedRule(Rule rule, InputEvent event) {
        return MatchedRule.builder()
                .tenantId(rule.tenantIdOf(event))
                .eventType(rule.eventTypeOf(event))
                .inputEvent(event)
                .rule(rule)
                .build();
    }
}
