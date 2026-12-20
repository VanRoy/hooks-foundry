package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Makes a past delivery due again, with a fresh retry budget. The dispatcher attempts it within its
 * poll interval, so the call returns as soon as the delivery is queued.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReplayWebhookUseCase {

    private final WebhookEventLogRepository eventLogRepository;

    public Result replayWebhook(UUID subscriptionId, UUID webhookId) {
        EventLog eventLog = eventLogRepository.findById(webhookId)
                .filter(e -> e.getSubscriptionId().equals(subscriptionId))
                .orElse(null);
        if (eventLog == null) {
            return new Result(webhookId, false, 0, "NOT_FOUND");
        }
        // Checked again by the update: the delivery may succeed meanwhile
        if (eventLog.getStatus() == EventLogStatus.SUCCESS || !eventLogRepository.requeue(webhookId)) {
            return new Result(webhookId, false, eventLog.getAttemptCount(), "ALREADY_SUCCESSFUL");
        }
        log.info("Delivery {} re-queued for subscription {}", eventLog.getEventId(), subscriptionId);
        return new Result(webhookId, true, eventLog.getAttemptCount(), "QUEUED");
    }

    public record Result(UUID webhookId, boolean replayed, int attemptCount, String status) {
    }
}
