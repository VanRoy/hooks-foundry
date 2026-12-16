package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import com.github.vanroy.hooksfoundry.domain.exceptions.RetryableDeliveryException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer.SingleRecordHeader;
import org.springframework.kafka.retrytopic.RetryTopicHeaders;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiFunction;

/**
 * Per-message jitter and {@code Retry-After} support for the delivery retry topics.
 * <p>
 * Spring Kafka computes one delay per retry topic at startup, so every message of a tier would
 * become due at the same offset from its failure. When an endpoint recovers, all its pending
 * deliveries would then hit it in waves. This function overrides the backoff-due header
 * (read with {@code lastHeader}) with {@code tierDelay ± jitter}, and pushes it later when the
 * endpoint sent {@code Retry-After}.
 * <p>
 * {@code Retry-After} is capped at the tier's upper jitter bound: retry partitions are consumed in
 * order, so a far-away due time would hold back every other delivery queued behind it.
 */
class JitteredBackOffHeaders implements BiFunction<ConsumerRecord<?, ?>, Exception, @Nullable Headers> {

    private final DeliveryProperties.Retry retry;
    private final Clock clock;

    JitteredBackOffHeaders(DeliveryProperties.Retry retry, Clock clock) {
        this.retry = retry;
        this.clock = clock;
    }

    @Override
    public @Nullable Headers apply(ConsumerRecord<?, ?> record, Exception exception) {
        RetryableDeliveryException retryable = findRetryable(exception);
        int attempt = attemptOf(record);
        if (retryable == null || attempt >= retry.getMaxAttempts()) {
            // Going to the DLT, or a non-delivery error: keep Spring's own (deterministic) timing
            return null;
        }
        long base = tierDelayMillis(attempt);
        long spread = (long) (base * retry.getJitter());
        long delay = base + (spread > 0 ? ThreadLocalRandom.current().nextLong(-spread, spread + 1) : 0);

        Duration retryAfter = retryable.getRetryAfter();
        if (retryAfter != null) {
            delay = Math.max(delay, Math.min(retryAfter.toMillis(), base + spread));
        }

        long due = clock.millis() + Math.max(delay, 0);
        RecordHeaders headers = new RecordHeaders();
        headers.add(new SingleRecordHeader(RetryTopicHeaders.DEFAULT_HEADER_BACKOFF_TIMESTAMP,
                BigInteger.valueOf(due).toByteArray()));
        return headers;
    }

    /** Delay of the retry topic a record failing at {@code attempt} (1-based) is sent to. */
    long tierDelayMillis(int attempt) {
        double delay = retry.getInitialInterval().toMillis() * Math.pow(retry.getMultiplier(), attempt - 1);
        return (long) Math.min(delay, retry.getMaxInterval().toMillis());
    }

    private static int attemptOf(ConsumerRecord<?, ?> record) {
        Header header = record.headers().lastHeader(RetryTopicHeaders.DEFAULT_HEADER_ATTEMPTS);
        if (header == null) {
            return 1;
        }
        byte[] value = header.value();
        if (value.length == Integer.BYTES) {
            return ByteBuffer.wrap(value).getInt();
        }
        return value.length == 1 ? Byte.toUnsignedInt(value[0]) : 1;
    }

    private static @Nullable RetryableDeliveryException findRetryable(Throwable exception) {
        for (Throwable t = exception; t != null; t = t.getCause()) {
            if (t instanceof RetryableDeliveryException retryable) {
                return retryable;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return null;
    }
}
