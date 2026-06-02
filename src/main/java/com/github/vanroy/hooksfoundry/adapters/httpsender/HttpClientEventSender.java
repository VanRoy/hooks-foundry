package com.github.vanroy.hooksfoundry.adapters.httpsender;

import com.github.vanroy.hooksfoundry.domain.models.Event;
import com.github.vanroy.hooksfoundry.domain.ports.EventSender;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class HttpClientEventSender implements EventSender {

    private final RestClient restClient;
    private final WebhookEventLogRepository eventLogRepository;

       @Override
    public void send(Event event) {
        List<EventLog> subscriptionLogs = eventLogRepository.findBySubscriptionId(event.getSubscriptionId());
        EventLog log = subscriptionLogs.stream().findFirst()
                      .orElseGet(() -> createNewLog(event));

        try {
             restClient.post()
                           .uri(event.getDestination())
                           .contentType(MediaType.APPLICATION_JSON)
                           .body(event.getPayload())
                           .retrieve()
                           .toBodilessEntity();
             
             logEvent(log, "Webhook sent successfully to destination: {}", event.getDestination());
             eventLogRepository.updateStatus(log.getId(), EventLogStatus.SUCCESS, null);
              } catch (RestClientException e) {
            logEvent(log, "Webhook failed to destination: {}, error: {}", event.getDestination(), e.getMessage());
            eventLogRepository.updateStatus(log.getId(), EventLogStatus.FAILED, e.getMessage());
             }
         }

    private void logEvent(EventLog log, String message, Object... args) {
        org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(HttpClientEventSender.class);
        logger.info(message, args);
     }

    private EventLog createNewLog(Event event) {
        return eventLogRepository.create(
                EventLog.builder()
                           .id(UUID.randomUUID())
                           .subscriptionId(event.getSubscriptionId())
                           .eventId(event.getId())
                           .destination(event.getDestination())
                           .payload(event.getPayload())
                           .signature(event.getSignature())
                           .attemptCount(0)
                           .status(EventLogStatus.PENDING)
                           .build()
        );
     }
}
