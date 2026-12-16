package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.InputEvent;
import com.github.vanroy.hooksfoundry.domain.models.MatchedRule;
import com.github.vanroy.hooksfoundry.domain.models.RuleMatcher;
import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.ports.DeliveryPublisher;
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
 * {@link Delivery} per enabled subscription. HTTP delivery and its retries happen
 * asynchronously in the delivery stage, so a slow or failing endpoint never blocks ingestion.
 */
@Slf4j
@Service
public class ProcessInputEventUseCase {

    private final DeliveryPublisher deliveryPublisher;
    private final SubscriptionRepository subscriptionRepository;
    private final RuleMatcher ruleMatcher;

    public ProcessInputEventUseCase(DeliveryPublisher deliveryPublisher, RuleRepository ruleRepository,
                                    SubscriptionRepository subscriptionRepository) {
        this.deliveryPublisher = deliveryPublisher;
        this.ruleMatcher = new RuleMatcher(ruleRepository.findAll());
        this.subscriptionRepository = subscriptionRepository;
    }

    /**
     * @param inputEvent the parsed input event
     * @param sourceId   stable identifier of the input (e.g. {@code topic/partition/offset}); event ids are
     *                   derived from it, so re-processing the same input yields the same ids
     */
    public void execute(InputEvent inputEvent, String sourceId) {
        var matchedRules = this.ruleMatcher.evaluate(inputEvent);
        if (matchedRules.isEmpty()) {
            log.atDebug().addArgument(inputEvent::asString).log("Not matched event : {}");
            return;
        }

        List<Delivery> deliveries = new ArrayList<>();
        for (MatchedRule rule : matchedRules) {
            var subscriptions = this.subscriptionRepository
                    .findEnabledByTenantAndEventType(rule.getTenantId(), rule.getEventType());
            if (subscriptions.isEmpty()) {
                continue;
            }
            var payload = rule.transformPayload();
            for (Subscription subscription : subscriptions) {
                deliveries.add(new Delivery(
                        eventId(sourceId, rule, subscription),
                        subscription.getId(),
                        rule.getEventType(),
                        payload));
            }
        }

        log.info("Matched {} rules, publishing {} deliveries", matchedRules.size(), deliveries.size());
        if (!deliveries.isEmpty()) {
            this.deliveryPublisher.publish(deliveries);
        }
    }

    private static UUID eventId(String sourceId, MatchedRule rule, Subscription subscription) {
        String name = sourceId + "/" + rule.getRuleId() + "/" + subscription.getId();
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }
}
