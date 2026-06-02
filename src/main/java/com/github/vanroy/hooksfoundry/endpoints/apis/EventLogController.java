package com.github.vanroy.hooksfoundry.endpoints.apis;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.usecases.ReplayWebhookUseCase;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.EventLogDTO;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.ReplayWebhookResponseDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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

@Slf4j
@RestController
@RequestMapping("/api/webhook-events")
@RequiredArgsConstructor
public class EventLogController {

    private final WebhookEventLogRepository eventLogRepository;
    private final ReplayWebhookUseCase replayWebhookUseCase;

     @PostMapping("/replay/{subscriptionId}/{webhookId}")
    public ResponseEntity<ReplayWebhookResponseDTO> replayWebhook(
               @PathVariable UUID subscriptionId,
               @PathVariable UUID webhookId
           ) {
          ReplayWebhookResponseDTO response = replayWebhookUseCase.replayWebhook(subscriptionId, webhookId);
         return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
      }

      @GetMapping("/subscription/{subscriptionId}")
    public ResponseEntity<List<EventLogDTO>> getWebhookLogsBySubscription(
               @PathVariable UUID subscriptionId
           ) {
          List<EventLog> logS = eventLogRepository.findBySubscriptionId(subscriptionId);
          List<EventLogDTO> dtos = logS.stream()
                  .map(log -> new EventLogDTO(
                     log.getId(),
                     log.getSubscriptionId(),
                     log.getEventId(),
                     log.getDestination(),
                     log.getStatus().name(),
                     log.getAttemptCount(),
                     log.getLastAttemptAt(),
                     log.getErrorMessage(),
                     log.getCreatedAt()
                  ))
                  .toList();
          return ResponseEntity.ok(dtos);
      }

     @GetMapping("/status/{subscriptionId}")
    public ResponseEntity<List<EventLogDTO>> getWebhookLogsByStatus(
               @PathVariable UUID subscriptionId,
               @RequestParam(required = false) EventLogStatus status
           ) {
          List<EventLog> logs = status != null
                   ? eventLogRepository.findByStatus(status)
                   : eventLogRepository.findBySubscriptionId(subscriptionId);

          List<EventLogDTO> dtos = logs.stream()
                   .map(log -> new EventLogDTO(
                      log.getId(),
                      log.getSubscriptionId(),
                      log.getEventId(),
                      log.getDestination(),
                      log.getStatus().name(),
                      log.getAttemptCount(),
                      log.getLastAttemptAt(),
                      log.getErrorMessage(),
                      log.getCreatedAt()
                   ))
                   .toList();
          return ResponseEntity.ok(dtos);
      }
}
