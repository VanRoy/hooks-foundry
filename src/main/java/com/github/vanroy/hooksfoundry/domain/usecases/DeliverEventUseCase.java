package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.exceptions.NonRetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.exceptions.RetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.Event;
import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.ports.EventSender;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Delivery stage: performs one attempt of one {@link Delivery} and records it in the event log.
 * Failures are rethrown so the messaging layer can schedule a retry or dead-letter the delivery.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeliverEventUseCase {

    private final EventSender sender;
    private final SubscriptionRepository subscriptionRepository;
    private final WebhookEventLogRepository eventLogRepository;

    /**
     * @throws RetryableDeliveryException    on a transient failure
     * @throws NonRetryableDeliveryException on a permanent failure
     */
    public void deliver(Delivery delivery) {
        var subscription = subscriptionRepository.findById(delivery.subscriptionId()).orElse(null);
        if (subscription == null) {
            log.warn("Discarding delivery {}: subscription {} no longer exists",
                    delivery.eventId(), delivery.subscriptionId());
            return;
        }
        if (!subscription.isEnabled()) {
            log.info("Discarding delivery {}: subscription {} is {}",
                    delivery.eventId(), subscription.getId(), subscription.getStatus());
            record(delivery, subscription, null, EventLogStatus.DISCARDED, null,
                    "Subscription is " + subscription.getStatus());
            return;
        }

        Instant timestamp = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Event event = Event.builder()
                .id(delivery.eventId())
                .subscriptionId(subscription.getId())
                .type(delivery.type())
                .destination(subscription.getUrl())
                .timestamp(timestamp)
                .signature(subscription.sign(delivery.eventId(), timestamp, delivery.payload()))
                .payload(delivery.payload())
                .build();

        try {
            int status = sender.send(event);
            record(delivery, subscription, event.getSignature(), EventLogStatus.SUCCESS, status, null);
        } catch (RetryableDeliveryException e) {
            record(delivery, subscription, event.getSignature(), EventLogStatus.RETRYING, e.getHttpStatus(), e.getMessage());
            throw e;
        } catch (NonRetryableDeliveryException e) {
            record(delivery, subscription, event.getSignature(), EventLogStatus.FAILED, e.getHttpStatus(), e.getMessage());
            throw e;
        }
    }

    /**
     * Retries are exhausted or the failure is permanent: nothing more will be attempted
     * until someone replays the delivery.
     */
    public void deadLetter(Delivery delivery, @Nullable String reason) {
        log.warn("Delivery {} to subscription {} dead-lettered: {}",
                delivery.eventId(), delivery.subscriptionId(), reason);
        eventLogRepository.updateStatusByEventId(delivery.eventId(), EventLogStatus.DEAD_LETTER, reason);
    }

    private void record(Delivery delivery, Subscription subscription, @Nullable String signature,
                        EventLogStatus status, @Nullable Integer httpStatus, @Nullable String error) {
        Instant now = Instant.now();
        eventLogRepository.recordAttempt(EventLog.builder()
                .id(UUID.randomUUID())
                .subscriptionId(subscription.getId())
                .eventId(delivery.eventId())
                .eventType(delivery.type())
                .destination(subscription.getUrl())
                .status(status)
                .attemptCount(1)
                .lastAttemptAt(now)
                .lastHttpStatus(httpStatus)
                .errorMessage(error)
                .payload(delivery.payload())
                .signature(signature)
                .connector(delivery.connector())
                .createdAt(now)
                .build());
    }
}
