package com.github.vanroy.hooksfoundry.domain.models;

import com.fasterxml.jackson.databind.node.TextNode;
import lombok.Builder;
import lombok.Getter;

import java.util.Map;
import java.util.UUID;

@Builder
public class MatchedRule {

    /** Predefined template variable: the resolved event type, as a JSON string. */
    public static final String EVENT_TYPE_VARIABLE = "hf.event.type";
    /** Predefined template variable: the whole input event, as JSON. */
    public static final String EVENT_VARIABLE = "hf.event";

    @Getter
    private final String eventType;
    @Getter
    private final String tenantId;
    private final Rule rule;
    private final InputEvent inputEvent;

    public UUID getRuleId() {
        return this.rule.getId();
    }

    public String transformPayload() {
        return this.rule.transformPayload(
                Map.of(
                        EVENT_TYPE_VARIABLE, TextNode.valueOf(eventType).toString(),
                        EVENT_VARIABLE, inputEvent.asString()
                ),
                inputEvent
        );
    }
}
