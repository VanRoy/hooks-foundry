package com.github.vanroy.hooksfoundry.endpoints.messaging.kafka;

import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.ConnectorsProperties;
import com.github.vanroy.hooksfoundry.endpoints.messaging.UnprocessableInputException;
import com.jayway.jsonpath.JsonPathException;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * Error handling of the ingest stage. Poison input (unparseable, rule evaluation failure) is
 * dead-lettered immediately; transient failures are retried in place with a short, bounded
 * backoff, then dead-lettered.
 */
@Slf4j
final class IngestErrorHandlerFactory {

    private IngestErrorHandlerFactory() {
    }

    static DefaultErrorHandler create(ConnectorsProperties.Kafka connector, KafkaTemplate<String, byte[]> dlqTemplate) {
        ConnectorsProperties.Kafka.IngestRetryProperties props = connector.getIngestRetry();

        ExponentialBackOff backOff = new ExponentialBackOff();
        backOff.setInitialInterval(props.getInitialBackoffMs());
        backOff.setMaxInterval(props.getMaxBackoffMs());
        backOff.setMultiplier(2.0);
        // ExponentialBackOff takes an absolute jitter in ms; the config expresses it as a fraction
        backOff.setJitter((long) (props.getInitialBackoffMs() * props.getJitterFactor()));
        // maxAttempts counts the first delivery; the backoff only counts retries
        backOff.setMaxAttempts(Math.max(0, props.getMaxAttempts() - 1));

        String dlqTopic = connector.getDlqTopic();
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(dlqTemplate, (record, exception) -> {
            log.error("Dead-lettering input record {}-{}@{} to {}",
                    record.topic(), record.partition(), record.offset(), dlqTopic, exception);
            return new TopicPartition(dlqTopic, -1);
        });

        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(UnprocessableInputException.class, JsonPathException.class);
        return handler;
    }
}
