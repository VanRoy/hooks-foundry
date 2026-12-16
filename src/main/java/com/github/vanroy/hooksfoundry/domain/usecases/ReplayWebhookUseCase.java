package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.ports.DeliveryPublisher;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * Re-enqueues a past delivery. It goes through the regular delivery pipeline again,
 * with a fresh retry budget, so the call returns as soon as the delivery is queued.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReplayWebhookUseCase {

    private final DeliveryPublisher deliveryPublisher;
    private final WebhookEventLogRepository eventLogRepository;

    public Result replayWebhook(UUID subscriptionId, UUID webhookId) {
        EventLog eventLog = eventLogRepository.findById(webhookId)
                .filter(e -> e.getSubscriptionId().equals(subscriptionId))
                .orElse(null);
        if (eventLog == null) {
            return new Result(webhookId, false, 0, "NOT_FOUND");
        }
        if (eventLog.getStatus() == EventLogStatus.SUCCESS) {
            return new Result(webhookId, false, eventLog.getAttemptCount(), "ALREADY_SUCCESSFUL");
        }

        UUID eventId = eventLog.getEventId();
        String eventType = eventLog.getEventType();
        String payload = eventLog.getPayload();
        if (eventId == null || eventType == null || payload == null) {
            // Rows written before deliveries were tracked per event cannot be rebuilt
            return new Result(webhookId, false, eventLog.getAttemptCount(), "NOT_REPLAYABLE");
        }

        // Mark first: the delivery may complete (and record SUCCESS) before publish() returns
        eventLogRepository.updateStatusByEventId(eventId, EventLogStatus.PENDING, null);
        try {
            deliveryPublisher.publish(List.of(new Delivery(eventId, subscriptionId, eventType, payload)));
        } catch (RuntimeException e) {
            eventLogRepository.updateStatusByEventId(eventId, eventLog.getStatus(), eventLog.getErrorMessage());
            throw e;
        }
        log.info("Delivery {} re-queued for subscription {}", eventId, subscriptionId);
        return new Result(webhookId, true, eventLog.getAttemptCount(), "QUEUED");
    }

    public record Result(UUID webhookId, boolean replayed, int attemptCount, String status) {
    }
}
