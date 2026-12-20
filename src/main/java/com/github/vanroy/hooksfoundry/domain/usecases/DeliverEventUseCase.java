package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.exceptions.NonRetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.exceptions.RetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.DeliveryPolicy;
import com.github.vanroy.hooksfoundry.domain.models.DueDelivery;
import com.github.vanroy.hooksfoundry.domain.models.Event;
import com.github.vanroy.hooksfoundry.domain.ports.EventSender;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository.Attempt;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Delivery stage. New deliveries are stored, then attempted right away where their input is consumed;
 * those that fail are left in the delivery log, due at their next attempt time, for the dispatcher.
 * <p>
 * Each attempt is recorded on the delivery's row: an attempt that is never recorded (crash) leaves the
 * delivery due again once its lease expires, so every delivery is attempted at least once.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeliverEventUseCase {

    private final EventSender sender;
    private final SubscriptionRepository subscriptionRepository;
    private final WebhookEventLogRepository eventLogRepository;
    private final DeliveryPolicy policy;

    /**
     * Store the deliveries of an input event and attempt the new ones, in parallel. Returns once every
     * attempt is recorded; the input can then be acknowledged, whatever the outcome of the attempts.
     * Deliveries that already existed (input processed again) are left to the dispatcher, so a webhook is
     * not sent twice because its input was.
     *
     * @throws RuntimeException when the deliveries could not be stored: the input must be processed again
     */
    public void deliverNew(List<Delivery> deliveries) {
        if (deliveries.isEmpty()) {
            return;
        }
        Set<UUID> created = eventLogRepository.createPending(deliveries, policy.lease());
        List<Delivery> pending = deliveries.stream().filter(d -> created.contains(d.eventId())).toList();
        if (pending.size() < deliveries.size()) {
            log.debug("{} of {} deliveries already exist, left to the dispatcher",
                    deliveries.size() - pending.size(), deliveries.size());
        }
        if (pending.size() == 1) {
            attemptQuietly(new DueDelivery(pending.getFirst(), 1));
            return;
        }
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            pending.forEach(delivery -> executor.execute(() -> attemptQuietly(new DueDelivery(delivery, 1))));
        }
    }

    /**
     * One attempt of a due delivery, recorded with its outcome: success, next attempt time, or dead letter.
     *
     * @throws RuntimeException when the outcome could not be recorded: the delivery stays due after its lease
     */
    public EventLogStatus attempt(DueDelivery due) {
        return attempt(due.delivery(), due.attempt(), true).status();
    }

    /**
     * Store a delivery and make a single attempt that is never retried (test webhooks).
     */
    public Outcome attemptOnce(Delivery delivery) {
        eventLogRepository.createPending(List.of(delivery), policy.lease());
        return attempt(delivery, 1, false);
    }

    /**
     * @param status     status recorded by the attempt
     * @param httpStatus status of the endpoint's response, when it answered with an error
     */
    public record Outcome(EventLogStatus status, @Nullable Integer httpStatus, @Nullable String error) {
    }

    private void attemptQuietly(DueDelivery due) {
        try {
            attempt(due);
        } catch (RuntimeException e) {
            log.error("Delivery {}: attempt could not be recorded, retried once its lease expires",
                    due.delivery().eventId(), e);
        }
    }

    private Outcome attempt(Delivery delivery, int attempt, boolean retryable) {
        var subscription = subscriptionRepository.findById(delivery.subscriptionId()).orElse(null);
        if (subscription == null) {
            log.info("Discarding delivery {}: subscription {} no longer exists",
                    delivery.eventId(), delivery.subscriptionId());
            return record(delivery, EventLogStatus.DISCARDED, null, null, null, "Subscription no longer exists", null);
        }
        if (!subscription.isEnabled()) {
            log.info("Discarding delivery {}: subscription {} is {}",
                    delivery.eventId(), subscription.getId(), subscription.getStatus());
            return record(delivery, EventLogStatus.DISCARDED, subscription.getUrl(), null, null,
                    "Subscription is " + subscription.getStatus(), null);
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
        String url = subscription.getUrl();
        String signature = event.getSignature();

        int status;
        try {
            status = sender.send(event);
        } catch (NonRetryableDeliveryException e) {
            EventLogStatus failed = retryable ? EventLogStatus.DEAD_LETTER : EventLogStatus.FAILED;
            log.warn("Delivery {} to subscription {} failed permanently: {}",
                    delivery.eventId(), subscription.getId(), e.getMessage());
            return record(delivery, failed, url, signature, e.getHttpStatus(), e.getMessage(), null);
        } catch (RetryableDeliveryException e) {
            return failed(delivery, attempt, retryable, url, signature, e.getHttpStatus(), e.getMessage(),
                    e.getRetryAfter());
        } catch (RuntimeException e) {
            // A bug or an unexpected client failure: treated as transient, so that the delivery is not lost
            log.error("Delivery {}: unexpected failure", delivery.eventId(), e);
            return failed(delivery, attempt, retryable, url, signature, null, "Unexpected error: " + e, null);
        }
        return record(delivery, EventLogStatus.SUCCESS, url, signature, status, null, null);
    }

    private Outcome failed(Delivery delivery, int attempt, boolean retryable, String url, String signature,
                           @Nullable Integer httpStatus, @Nullable String error, @Nullable Duration retryAfter) {
        if (!retryable) {
            return record(delivery, EventLogStatus.FAILED, url, signature, httpStatus, error, null);
        }
        if (!policy.retry().canRetry(attempt)) {
            log.warn("Delivery {} to subscription {} dead-lettered after {} attempts: {}",
                    delivery.eventId(), delivery.subscriptionId(), attempt, error);
            return record(delivery, EventLogStatus.DEAD_LETTER, url, signature, httpStatus, error, null);
        }
        Duration delay = policy.retry().nextDelay(attempt, retryAfter);
        log.info("Delivery {} attempt {} failed ({}), retried in {}", delivery.eventId(), attempt, error, delay);
        return record(delivery, EventLogStatus.RETRYING, url, signature, httpStatus, error, delay);
    }

    private Outcome record(Delivery delivery, EventLogStatus status, @Nullable String destination,
                           @Nullable String signature, @Nullable Integer httpStatus, @Nullable String error,
                           @Nullable Duration retryIn) {
        eventLogRepository.recordAttempt(
                new Attempt(delivery.eventId(), status, destination, signature, httpStatus, error, retryIn));
        return new Outcome(status, status == EventLogStatus.SUCCESS ? null : httpStatus, error);
    }
}
