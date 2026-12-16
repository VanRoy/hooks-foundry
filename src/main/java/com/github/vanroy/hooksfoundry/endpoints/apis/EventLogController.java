package com.github.vanroy.hooksfoundry.endpoints.apis;

import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import com.github.vanroy.hooksfoundry.domain.usecases.ReplayWebhookUseCase;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.EventLogDTO;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.ReplayWebhookResponseDTO;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/webhook-events")
@RequiredArgsConstructor
public class EventLogController {

    private final WebhookEventLogRepository eventLogRepository;
    private final ReplayWebhookUseCase replayWebhookUseCase;

    /**
     * Re-queue a delivery. Returns 202 once queued: the outcome shows up in the event log.
     */
    @PostMapping("/replay/{subscriptionId}/{webhookId}")
    public ResponseEntity<ReplayWebhookResponseDTO> replayWebhook(@PathVariable UUID subscriptionId,
                                                                  @PathVariable UUID webhookId) {
        var result = replayWebhookUseCase.replayWebhook(subscriptionId, webhookId);
        HttpStatus status = switch (result.status()) {
            case "QUEUED" -> HttpStatus.ACCEPTED;
            case "NOT_FOUND" -> HttpStatus.NOT_FOUND;
            default -> HttpStatus.CONFLICT;
        };
        return ResponseEntity.status(status).body(new ReplayWebhookResponseDTO(
                result.webhookId(), result.replayed(), result.attemptCount(), result.status()));
    }

    @GetMapping("/subscription/{subscriptionId}")
    public List<EventLogDTO> getWebhookLogsBySubscription(@PathVariable UUID subscriptionId) {
        return eventLogRepository.findBySubscriptionId(subscriptionId).stream()
                .map(EventLogDTO::of)
                .toList();
    }

    @GetMapping("/status/{subscriptionId}")
    public List<EventLogDTO> getWebhookLogsByStatus(@PathVariable UUID subscriptionId,
                                                    @RequestParam(required = false) @Nullable EventLogStatus status) {
        // Always scoped to the subscription: filtering by status alone exposed every tenant's logs
        return eventLogRepository.findBySubscriptionId(subscriptionId).stream()
                .filter(log -> status == null || log.getStatus() == status)
                .map(EventLogDTO::of)
                .toList();
    }
}
