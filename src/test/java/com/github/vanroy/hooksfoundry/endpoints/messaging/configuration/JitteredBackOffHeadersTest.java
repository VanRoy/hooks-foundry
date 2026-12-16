package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import com.github.vanroy.hooksfoundry.domain.exceptions.NonRetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.exceptions.RetryableDeliveryException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Headers;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.retrytopic.RetryTopicHeaders;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class JitteredBackOffHeadersTest {

    private static final Instant NOW = Instant.parse("2026-12-16T10:00:00Z");

    private final DeliveryProperties.Retry retry = retry();
    private final JitteredBackOffHeaders headers =
            new JitteredBackOffHeaders(retry, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void tierDelaysGrowExponentiallyUpToMaxInterval() {
        assertThat(headers.tierDelayMillis(1)).isEqualTo(10_000);
        assertThat(headers.tierDelayMillis(2)).isEqualTo(20_000);
        assertThat(headers.tierDelayMillis(3)).isEqualTo(40_000);
        assertThat(headers.tierDelayMillis(20)).isEqualTo(3_600_000);
    }

    @Test
    void dueTimeIsSpreadAroundTheTierDelay() {
        Set<Long> delays = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            long delay = dueOf(headers.apply(record(2), retryable(null))) - NOW.toEpochMilli();
            assertThat(delay).isBetween(14_000L, 26_000L); // 20s ± 30%
            delays.add(delay);
        }
        assertThat(delays).hasSizeGreaterThan(50);
    }

    @Test
    void retryAfterPushesDueTimeLaterButStaysWithinTheTier() {
        long delay = dueOf(headers.apply(record(1), retryable(Duration.ofSeconds(12)))) - NOW.toEpochMilli();
        assertThat(delay).isBetween(12_000L, 13_000L);

        long capped = dueOf(headers.apply(record(1), retryable(Duration.ofHours(1)))) - NOW.toEpochMilli();
        assertThat(capped).isEqualTo(13_000L); // 10s + 30%
    }

    @Test
    void retryableCauseIsFoundThroughListenerWrapper() {
        var wrapped = new ListenerExecutionFailedException("listener failed", retryable(null));
        assertThat(headers.apply(record(1), wrapped)).isNotNull();
    }

    @Test
    void noHeaderWhenGoingToTheDeadLetterTopic() {
        assertThat(headers.apply(record(retry.getMaxAttempts()), retryable(null))).isNull();
        assertThat(headers.apply(record(1), new NonRetryableDeliveryException("400", 400, null))).isNull();
        assertThat(headers.apply(record(1), new IllegalStateException("db down"))).isNull();
    }

    private static DeliveryProperties.Retry retry() {
        var retry = new DeliveryProperties.Retry();
        retry.setMaxAttempts(30);
        retry.setInitialInterval(Duration.ofSeconds(10));
        retry.setMultiplier(2.0);
        retry.setMaxInterval(Duration.ofHours(1));
        retry.setJitter(0.3);
        return retry;
    }

    private static RetryableDeliveryException retryable(@Nullable Duration retryAfter) {
        return new RetryableDeliveryException("HTTP 503", 503, retryAfter, null);
    }

    /** A record being processed at the given (1-based) attempt. */
    private static ConsumerRecord<String, String> record(int attempt) {
        var record = new ConsumerRecord<>("hooks-foundry.deliveries", 0, 0L, "key", "value");
        if (attempt > 1) {
            record.headers().add(RetryTopicHeaders.DEFAULT_HEADER_ATTEMPTS,
                    ByteBuffer.allocate(Integer.BYTES).putInt(attempt).array());
        }
        return record;
    }

    private static long dueOf(@Nullable Headers headers) {
        var header = Objects.requireNonNull(headers, "backoff headers")
                .lastHeader(RetryTopicHeaders.DEFAULT_HEADER_BACKOFF_TIMESTAMP);
        return new BigInteger(Objects.requireNonNull(header, "backoff timestamp").value()).longValue();
    }
}
