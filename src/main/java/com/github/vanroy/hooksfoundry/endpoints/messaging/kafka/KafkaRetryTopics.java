package com.github.vanroy.hooksfoundry.endpoints.messaging.kafka;

import com.github.vanroy.hooksfoundry.adapters.messaging.DeliveryCodec;
import com.github.vanroy.hooksfoundry.adapters.messaging.ReplayTarget;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.DeliveryResult;
import com.github.vanroy.hooksfoundry.endpoints.messaging.RetryDelays;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.core.KafkaTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Retry topics of the deliveries read by Kafka connectors: one topic per distinct delay of the
 * retry schedule ({@code <prefix>-<delay ms>}). Only failed deliveries go through them, each record
 * carrying its next attempt number and the time it becomes due. Their consumer pauses a partition
 * until its head record is due, so no thread sleeps, and a slow endpoint only delays the records
 * queued behind it in the same tier.
 */
@Slf4j
public class KafkaRetryTopics implements ReplayTarget {

    static final String ATTEMPT_HEADER = "hf-attempt";
    static final String DUE_AT_HEADER = "hf-due-at";

    private static final long SEND_TIMEOUT_SECONDS = 30;

    private final KafkaTemplate<String, String> template;
    private final RetryDelays delays;
    private final String prefix;
    private final Set<String> connectors;
    private final Clock clock;

    public KafkaRetryTopics(KafkaTemplate<String, String> template, RetryDelays delays, String prefix,
                            Collection<String> connectors, Clock clock) {
        this.template = template;
        this.delays = delays;
        this.prefix = prefix;
        this.connectors = Set.copyOf(connectors);
        this.clock = clock;
    }

    /** Every retry topic, shortest delay first. */
    public List<String> topics() {
        Set<String> topics = new LinkedHashSet<>();
        topics.add(topicFor(1)); // replays enter there, even when retries are disabled
        for (int attempt = 1; attempt < delays.maxAttempts(); attempt++) {
            topics.add(topicFor(attempt));
        }
        return List.copyOf(topics);
    }

    String topicFor(int failedAttempt) {
        return prefix + "-" + delays.nominalMillis(failedAttempt);
    }

    /**
     * Schedules the next attempt of the deliveries that need one, and blocks until the broker
     * acknowledged them all (the caller then commits its own record).
     */
    public void schedule(Collection<DeliveryResult> results, int failedAttempt) {
        List<CompletableFuture<?>> sends = results.stream()
                .filter(DeliveryResult::needsRetry)
                .<CompletableFuture<?>>map(r -> {
                    // Records of a retry topic are consumed in order: Retry-After is capped at the
                    // tier's upper bound so that one record doesn't hold back the others
                    long delay = delays.nextDelayMillis(failedAttempt, r.retryAfter(),
                            delays.upperBoundMillis(failedAttempt));
                    return send(topicFor(failedAttempt), r.delivery(), failedAttempt + 1, clock.millis() + delay);
                })
                .toList();
        await(sends);
    }

    @Override
    public boolean handles(@Nullable String connector) {
        // Rows written before connectors were recorded came from Kafka, the only transport then
        return connector == null || connectors.contains(connector);
    }

    @Override
    public void enqueue(Delivery delivery) {
        await(List.of(send(topicFor(1), delivery, 1, clock.millis())));
    }

    private CompletableFuture<?> send(String topic, Delivery delivery, int attempt, long dueAt) {
        // Keyed by subscription: one subscription's retries share a partition
        var record = new ProducerRecord<>(topic, null, delivery.subscriptionId().toString(),
                DeliveryCodec.encode(delivery), List.<Header>of(
                header(ATTEMPT_HEADER, String.valueOf(attempt)),
                header(DUE_AT_HEADER, String.valueOf(dueAt))));
        log.debug("Delivery {} attempt {} scheduled on {} at {}", delivery.eventId(), attempt, topic, dueAt);
        return template.send(record);
    }

    private static void await(List<CompletableFuture<?>> sends) {
        if (sends.isEmpty()) {
            return;
        }
        try {
            CompletableFuture.allOf(sends.toArray(CompletableFuture[]::new)).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while scheduling delivery retries", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Failed to schedule delivery retries", e);
        }
    }

    private static Header header(String name, String value) {
        return new RecordHeader(name, value.getBytes(StandardCharsets.UTF_8));
    }

    static long longHeader(Headers headers, String name, long defaultValue) {
        Header header = headers.lastHeader(name);
        if (header == null) {
            return defaultValue;
        }
        try {
            return Long.parseLong(new String(header.value(), StandardCharsets.UTF_8));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    Duration untilDue(long dueAt) {
        return Duration.ofMillis(Math.max(0, dueAt - clock.millis()));
    }
}
