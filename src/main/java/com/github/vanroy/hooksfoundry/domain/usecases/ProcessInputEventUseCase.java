package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.InputEvent;
import com.github.vanroy.hooksfoundry.domain.models.MatchedRule;
import com.github.vanroy.hooksfoundry.domain.models.RuleMatcher;
import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.ports.RuleRepository;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Ingest stage: matches an input event against the rules and fans it out into one
 * {@link Delivery} per enabled subscription, then hands them to {@link DeliverEventUseCase}.
 */
@Slf4j
@Service
public class ProcessInputEventUseCase {

    private final SubscriptionRepository subscriptionRepository;
    private final RuleMatcher ruleMatcher;

    public ProcessInputEventUseCase(RuleRepository ruleRepository, SubscriptionRepository subscriptionRepository) {
        this.ruleMatcher = new RuleMatcher(ruleRepository.findAll());
        this.subscriptionRepository = subscriptionRepository;
    }

    /**
     * @param inputEvent the parsed input event
     * @param sourceId   stable identifier of the input (producer event id, or e.g. {@code topic/partition/offset});
     *                   event ids are derived from it, so re-processing the same input yields the same ids
     * @param connector  name of the connector the event was read from
     */
    public List<Delivery> plan(InputEvent inputEvent, String sourceId, String connector) {
        var matchedRules = this.ruleMatcher.evaluate(inputEvent);
        if (matchedRules.isEmpty()) {
            log.atDebug().addArgument(inputEvent::asString).log("Not matched event : {}");
            return List.of();
        }

        List<Delivery> deliveries = new ArrayList<>();
        for (MatchedRule rule : matchedRules) {
            var subscriptions = this.subscriptionRepository
                    .findEnabledByTenantAndEventType(rule.getTenantId(), rule.getEventType());
            if (subscriptions.isEmpty()) {
                continue;
            }
            var payload = rule.transformPayload();
            UUID inputEventId = id(sourceId + "/" + rule.getRuleId());
            for (Subscription subscription : subscriptions) {
                deliveries.add(new Delivery(
                        id(sourceId + "/" + rule.getRuleId() + "/" + subscription.getId()),
                        inputEventId,
                        subscription.getId(),
                        rule.getEventType(),
                        payload,
                        connector));
            }
        }

        log.info("Matched {} rules, {} deliveries", matchedRules.size(), deliveries.size());
        return deliveries;
    }

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }
}
