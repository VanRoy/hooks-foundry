package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.exceptions.NonRetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.exceptions.RetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.DeliveryResult;
import com.github.vanroy.hooksfoundry.domain.models.DeliveryResult.Outcome;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Attempts the deliveries of one message (an input event's fan-out, or a single rescheduled
 * delivery) right where the message is consumed, in parallel.
 * <p>
 * A message can be consumed again (partial failure of a fan-out retried as a whole, redelivery
 * after a crash, duplicate retry record): deliveries already finished are skipped, so a
 * subscriber never receives the same webhook twice because another subscriber failed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeliverInPlaceUseCase {

    /** Final statuses: nothing will be attempted again unless the delivery is replayed. */
    private static final Set<EventLogStatus> FINISHED = EnumSet.of(
            EventLogStatus.SUCCESS, EventLogStatus.FAILED, EventLogStatus.DEAD_LETTER, EventLogStatus.DISCARDED);

    private final DeliverEventUseCase deliverEventUseCase;
    private final WebhookEventLogRepository eventLogRepository;

    /**
     * @param attempt     1-based attempt number of these deliveries
     * @param maxAttempts total attempts allowed, the first one included
     * @throws RuntimeException on an unexpected failure (e.g. database down): the message must be redelivered
     */
    public List<DeliveryResult> deliver(List<Delivery> deliveries, int attempt, int maxAttempts) {
        if (deliveries.isEmpty()) {
            return List.of();
        }
        Map<UUID, EventLogStatus> statuses = eventLogRepository.findStatusesByEventIds(
                deliveries.stream().map(Delivery::eventId).toList());

        List<DeliveryResult> results = new ArrayList<>(deliveries.size());
        List<Delivery> pending = new ArrayList<>(deliveries.size());
        for (Delivery delivery : deliveries) {
            if (FINISHED.contains(statuses.get(delivery.eventId()))) {
                log.debug("Skipping delivery {}: already {}", delivery.eventId(), statuses.get(delivery.eventId()));
                results.add(DeliveryResult.of(delivery, Outcome.SKIPPED));
            } else {
                pending.add(delivery);
            }
        }

        if (pending.size() == 1) {
            results.add(attempt(pending.getFirst(), attempt, maxAttempts));
            return results;
        }
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<DeliveryResult>> futures = pending.stream()
                    .map(delivery -> executor.submit(() -> attempt(delivery, attempt, maxAttempts)))
                    .toList();
            RuntimeException failure = null;
            for (Future<DeliveryResult> future : futures) {
                try {
                    results.add(future.get());
                } catch (ExecutionException e) {
                    // Wait for every attempt before failing: they are all recorded in the log
                    if (failure == null) {
                        failure = e.getCause() instanceof RuntimeException re
                                ? re : new IllegalStateException(e.getCause());
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while delivering", e);
                }
            }
            if (failure != null) {
                throw failure;
            }
        }
        return results;
    }

    private DeliveryResult attempt(Delivery delivery, int attempt, int maxAttempts) {
        try {
            deliverEventUseCase.deliver(delivery);
            return DeliveryResult.of(delivery, Outcome.DELIVERED);
        } catch (NonRetryableDeliveryException e) {
            deliverEventUseCase.deadLetter(delivery, null);
            return DeliveryResult.of(delivery, Outcome.DEAD_LETTERED);
        } catch (RetryableDeliveryException e) {
            if (attempt >= maxAttempts) {
                // The attempt already recorded the precise error; keep it
                deliverEventUseCase.deadLetter(delivery, null);
                return DeliveryResult.of(delivery, Outcome.DEAD_LETTERED);
            }
            return new DeliveryResult(delivery, Outcome.RETRY, e.getRetryAfter());
        }
    }
}
