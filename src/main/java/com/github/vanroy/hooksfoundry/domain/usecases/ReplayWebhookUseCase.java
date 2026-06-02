package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.models.Event;
import com.github.vanroy.hooksfoundry.domain.ports.EventSender;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.ReplayWebhookResponseDTO;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@RequiredArgsConstructor
public class ReplayWebhookUseCase {

    private final EventSender eventSender;
    private final WebhookEventLogRepository eventLogRepository;

    public ReplayWebhookResponseDTO replayWebhook(UUID subscriptionId, UUID webhookId) {
        Optional<EventLog> logOpt = eventLogRepository.findById(webhookId);
        if (logOpt.isEmpty()) {
            return new ReplayWebhookResponseDTO(webhookId, false, 0, "NOT_FOUND");
        }

        EventLog _log = logOpt.get();
        if (_log.getStatus() == EventLogStatus.SUCCESS) {
            return new ReplayWebhookResponseDTO(webhookId, false, _log.getAttemptCount(), "ALREADY_SUCCESSFUL");
        }

        List<EventLog> subscriptionLogs = eventLogRepository.findBySubscriptionId(subscriptionId);
        List<EventLog> eventLogs = subscriptionLogs.stream()
                .filter(e -> e.getId().equals(webhookId))
                .toList();

        if (eventLogs.isEmpty()) {
            return new ReplayWebhookResponseDTO(webhookId, false, 0, "NOT_FOUND");
        }

        EventLog eventLog = eventLogs.get(0);
        if (eventLog.getAttemptCount() >= 10) {
            return new ReplayWebhookResponseDTO(webhookId, false, 10, "MAX_RETRIES_EXCEEDED");
        }

        try {
            Event event = Event.builder()
                    .id(eventLog.getId())
                    .subscriptionId(eventLog.getSubscriptionId())
                    .type("webhook.replayed")
                    .destination(eventLog.getDestination())
                    .signature(eventLog.getSignature())
                    .payload(eventLog.getPayload())
                    .build();

            if (true) {
                eventSender.send(event);

                EventLog updatedLog = eventLogRepository.updateStatus(
                        webhookId,
                        EventLogStatus.SUCCESS,
                        null
                );
                return new ReplayWebhookResponseDTO(
                        webhookId,
                        true,
                        updatedLog.getAttemptCount(),
                        "SUCCESS"
                );
             }

         } catch (Exception e) {
            java.util.logging.Logger logger = java.util.logging.Logger.getLogger(ReplayWebhookUseCase.class.getName());
            logger.warning("Retry failed for webhook " + webhookId + ": " + e.getMessage());
            EventLog updatedLog = eventLogRepository.incrementAttempt(webhookId);
            eventLogRepository.updateStatus(
                    webhookId,
                    EventLogStatus.FAILED,
                    "Retry failed: " + e.getMessage()
            );
            return new ReplayWebhookResponseDTO(
                    webhookId,
                    false,
                    updatedLog.getAttemptCount(),
                    "FAILED"
            );
         }

        return new ReplayWebhookResponseDTO(webhookId, false, 0, "ERROR");
     }
}
