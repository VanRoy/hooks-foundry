package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.exceptions.NonRetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.exceptions.RetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.DeliveryResult;
import com.github.vanroy.hooksfoundry.domain.models.DeliveryResult.Outcome;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeliverInPlaceUseCaseTest {

    private final DeliverEventUseCase deliverEvent = mock(DeliverEventUseCase.class);
    private final WebhookEventLogRepository eventLog = mock(WebhookEventLogRepository.class);
    private final DeliverInPlaceUseCase useCase = new DeliverInPlaceUseCase(deliverEvent, eventLog);

    @Test
    void skipsDeliveriesFinishedByAnEarlierAttempt() {
        Delivery done = delivery();
        Delivery replayed = delivery();
        Delivery fresh = delivery();
        when(eventLog.findStatusesByEventIds(any())).thenReturn(Map.of(
                done.eventId(), EventLogStatus.SUCCESS,
                replayed.eventId(), EventLogStatus.PENDING));

        List<DeliveryResult> results = useCase.deliver(List.of(done, replayed, fresh), 2, 3);

        assertThat(results).extracting(r -> r.delivery().eventId(), DeliveryResult::outcome).containsExactlyInAnyOrder(
                tuple(done.eventId(), Outcome.SKIPPED),
                tuple(replayed.eventId(), Outcome.DELIVERED),
                tuple(fresh.eventId(), Outcome.DELIVERED));
        verify(deliverEvent, never()).deliver(done);
    }

    @Test
    void transientFailureIsRetriedWithTheRequestedDelay() {
        Delivery delivery = delivery();
        when(eventLog.findStatusesByEventIds(any())).thenReturn(Map.of());
        doThrow(new RetryableDeliveryException("HTTP 429", 429, Duration.ofSeconds(30), null))
                .when(deliverEvent).deliver(delivery);

        DeliveryResult result = useCase.deliver(List.of(delivery), 1, 3).getFirst();

        assertThat(result.outcome()).isEqualTo(Outcome.RETRY);
        assertThat(result.retryAfter()).isEqualTo(Duration.ofSeconds(30));
        verify(deliverEvent, never()).deadLetter(any(), any());
    }

    @Test
    void lastAttemptAndPermanentFailuresAreDeadLettered() {
        Delivery exhausted = delivery();
        Delivery rejected = delivery();
        when(eventLog.findStatusesByEventIds(any())).thenReturn(Map.of());
        doThrow(new RetryableDeliveryException("HTTP 503", 503, null, null)).when(deliverEvent).deliver(exhausted);
        doThrow(new NonRetryableDeliveryException("HTTP 400", 400, null)).when(deliverEvent).deliver(rejected);

        List<DeliveryResult> results = useCase.deliver(List.of(exhausted, rejected), 3, 3);

        assertThat(results).extracting(DeliveryResult::outcome).containsOnly(Outcome.DEAD_LETTERED);
        verify(deliverEvent).deadLetter(exhausted, null);
        verify(deliverEvent).deadLetter(rejected, null);
    }

    @Test
    void unexpectedFailurePropagatesOnceEveryAttemptIsDone() {
        Delivery broken = delivery();
        Delivery other = delivery();
        when(eventLog.findStatusesByEventIds(any())).thenReturn(Map.of());
        doThrow(new IllegalStateException("database down")).when(deliverEvent).deliver(broken);

        assertThatThrownBy(() -> useCase.deliver(List.of(broken, other), 1, 3))
                .isInstanceOf(IllegalStateException.class).hasMessage("database down");
        verify(deliverEvent).deliver(other);
    }

    private static Delivery delivery() {
        return new Delivery(UUID.randomUUID(), UUID.randomUUID(), "order.created", "{}", "main");
    }
}
