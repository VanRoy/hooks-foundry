package com.github.vanroy.hooksfoundry.endpoints.ui;

import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.Nav;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Model shared by every console page (sidebar counters).
 */
@ControllerAdvice(assignableTypes = {SubscriptionUiController.class, DeliveryUiController.class})
@RequiredArgsConstructor
class UiModelAdvice {

    private final SubscriptionRepository subscriptionRepository;
    private final WebhookEventLogRepository eventLogRepository;

    @ModelAttribute("nav")
    Nav nav() {
        long subscriptions = subscriptionRepository.countByStatus().values().stream().mapToLong(Long::longValue).sum();
        return new Nav(subscriptions, eventLogRepository.countByStatus(EventLogStatus.DEAD_LETTER));
    }
}
