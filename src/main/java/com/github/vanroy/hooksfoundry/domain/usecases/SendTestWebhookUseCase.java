package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.exceptions.NonRetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.exceptions.RetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Sends a signed test webhook to a subscription right away, once, so its owner can check the
 * endpoint and the signature verification. The attempt shows up in the delivery log; it is not retried.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SendTestWebhookUseCase {

    public static final String TEST_EVENT_TYPE = "hooks-foundry.test";

    private final DeliverEventUseCase deliverEventUseCase;
    private final WebhookEventLogRepository eventLogRepository;

    /**
     * @throws IllegalStateException when the subscription is not enabled (the webhook would be discarded)
     */
    public Result execute(Subscription subscription) {
        if (!subscription.isEnabled()) {
            throw new IllegalStateException("Subscription is " + subscription.getStatus() + ": enable it to send a test webhook");
        }
        UUID eventId = UUID.randomUUID();
        String payload = """
                {"type":"%s","timestamp":"%s","data":{"message":"Test webhook from Hooks Foundry","subscription_id":"%s"}}"""
                .formatted(TEST_EVENT_TYPE, Instant.now().truncatedTo(ChronoUnit.SECONDS), subscription.getId());
        Delivery delivery = new Delivery(eventId, subscription.getId(), TEST_EVENT_TYPE, payload, null);
        try {
            deliverEventUseCase.deliver(delivery);
            return new Result(eventId, true, null, null);
        } catch (RetryableDeliveryException e) {
            // Recorded as RETRYING, but test webhooks are never retried
            eventLogRepository.updateStatusByEventId(eventId, EventLogStatus.FAILED, null);
            return new Result(eventId, false, e.getHttpStatus(), e.getMessage());
        } catch (NonRetryableDeliveryException e) {
            return new Result(eventId, false, e.getHttpStatus(), e.getMessage());
        }
    }

    /**
     * @param eventId    {@code webhook-id} of the test webhook
     * @param httpStatus status of the endpoint's response, when it answered with an error
     */
    public record Result(UUID eventId, boolean delivered, @Nullable Integer httpStatus, @Nullable String error) {
    }
}
