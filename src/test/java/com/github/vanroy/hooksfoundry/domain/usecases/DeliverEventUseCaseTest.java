package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.exceptions.NonRetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.exceptions.RetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.DeliveryPolicy;
import com.github.vanroy.hooksfoundry.domain.models.DueDelivery;
import com.github.vanroy.hooksfoundry.domain.models.RetryPolicy;
import com.github.vanroy.hooksfoundry.domain.models.Signature;
import com.github.vanroy.hooksfoundry.domain.models.SignatureType;
import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.models.SubscriptionStatus;
import com.github.vanroy.hooksfoundry.domain.ports.EventSender;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository.Attempt;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeliverEventUseCaseTest {

    private static final Duration LEASE = Duration.ofSeconds(50);

    private final EventSender sender = mock(EventSender.class);
    private final SubscriptionRepository subscriptions = mock(SubscriptionRepository.class);
    private final WebhookEventLogRepository log = mock(WebhookEventLogRepository.class);
    private final DeliverEventUseCase useCase = new DeliverEventUseCase(sender, subscriptions, log,
            new DeliveryPolicy(new RetryPolicy(3, Duration.ofSeconds(10), 2.0, Duration.ofMinutes(1), 0), LEASE));

    private final Subscription subscription = subscription(SubscriptionStatus.ENABLED);

    @Test
    void attemptsOnlyTheDeliveriesCreatedByThisCall() throws Exception {
        Delivery existing = delivery();
        Delivery fresh = delivery();
        when(log.createPending(anyCollection(), any())).thenReturn(Set.of(fresh.eventId()));
        when(sender.send(any())).thenReturn(200);

        useCase.deliverNew(List.of(existing, fresh));

        verify(log).createPending(List.of(existing, fresh), LEASE);
        verify(sender, times(1)).send(any());
        assertThat(recorded().eventId()).isEqualTo(fresh.eventId());
        assertThat(recorded().status()).isEqualTo(EventLogStatus.SUCCESS);
    }

    @Test
    void transientFailureIsDueAgainAfterTheRequestedDelay() throws Exception {
        doThrow(new RetryableDeliveryException("HTTP 429", 429, Duration.ofSeconds(30), null)).when(sender).send(any());

        assertThat(useCase.attempt(new DueDelivery(delivery(), 1))).isEqualTo(EventLogStatus.RETRYING);

        Attempt attempt = recorded();
        assertThat(attempt.retryIn()).isEqualTo(Duration.ofSeconds(30));
        assertThat(attempt.httpStatus()).isEqualTo(429);
        assertThat(attempt.destination()).isEqualTo(subscription.getUrl());
        assertThat(attempt.signature()).startsWith("v1,");
    }

    @Test
    void lastAttemptIsDeadLettered() throws Exception {
        doThrow(new RetryableDeliveryException("HTTP 503", 503, null, null)).when(sender).send(any());

        assertThat(useCase.attempt(new DueDelivery(delivery(), 3))).isEqualTo(EventLogStatus.DEAD_LETTER);
        assertThat(recorded().retryIn()).isNull();
    }

    @Test
    void permanentFailureIsDeadLetteredRightAway() throws Exception {
        doThrow(new NonRetryableDeliveryException("HTTP 400", 400, null)).when(sender).send(any());

        assertThat(useCase.attempt(new DueDelivery(delivery(), 1))).isEqualTo(EventLogStatus.DEAD_LETTER);
    }

    @Test
    void unexpectedFailureIsRetriedRatherThanLost() throws Exception {
        doThrow(new IllegalStateException("boom")).when(sender).send(any());

        assertThat(useCase.attempt(new DueDelivery(delivery(), 1))).isEqualTo(EventLogStatus.RETRYING);
        assertThat(recorded().errorMessage()).contains("boom");
    }

    @Test
    void deliveryOfADeletedSubscriptionIsDiscarded() throws Exception {
        Delivery delivery = delivery();
        when(subscriptions.findById(subscription.getId())).thenReturn(Optional.empty());

        assertThat(useCase.attempt(new DueDelivery(delivery, 1))).isEqualTo(EventLogStatus.DISCARDED);
        verify(sender, never()).send(any());
        assertThat(recorded().destination()).isNull();
    }

    @Test
    void deliveryOfAPausedSubscriptionIsDiscarded() throws Exception {
        Subscription paused = subscription(SubscriptionStatus.PAUSED);
        when(subscriptions.findById(paused.getId())).thenReturn(Optional.of(paused));

        Delivery delivery = new Delivery(UUID.randomUUID(), UUID.randomUUID(), paused.getId(), "order.created", "{}", "main");
        assertThat(useCase.attempt(new DueDelivery(delivery, 1))).isEqualTo(EventLogStatus.DISCARDED);
        verify(sender, never()).send(any());
    }

    @Test
    void singleAttemptFailsWithoutRetry() throws Exception {
        doThrow(new RetryableDeliveryException("HTTP 503", 503, null, null)).when(sender).send(any());

        var outcome = useCase.attemptOnce(delivery());

        assertThat(outcome.status()).isEqualTo(EventLogStatus.FAILED);
        assertThat(outcome.httpStatus()).isEqualTo(503);
        assertThat(recorded().retryIn()).isNull();
    }

    private Attempt recorded() {
        ArgumentCaptor<Attempt> captor = ArgumentCaptor.forClass(Attempt.class);
        verify(log).recordAttempt(captor.capture());
        return captor.getValue();
    }

    private Delivery delivery() {
        when(subscriptions.findById(subscription.getId())).thenReturn(Optional.of(subscription));
        return new Delivery(UUID.randomUUID(), UUID.randomUUID(), subscription.getId(), "order.created", "{}", "main");
    }

    private static Subscription subscription(SubscriptionStatus status) {
        return Subscription.builder()
                .id(UUID.randomUUID())
                .tenantId("tenant")
                .name("name")
                .url("https://example.com/hooks")
                .status(status)
                .eventTypes(Set.of("order.created"))
                .signatures(new ArrayDeque<>(List.of(Signature.generate(SignatureType.SYMMETRIC))))
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
    }
}
