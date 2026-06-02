package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.TopicPartitionOffset;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.BackOffExecution;
import org.springframework.util.backoff.FixedBackOff;

import java.util.List;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class WebhookRetryConfiguration {

    private final ConnectorsProperties connectorsProperties;
    private final ConnectorsProperties.Kafka kafkaconfig;
    private final WebhookEventLogRepository eventLogRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;

    public DefaultErrorHandler createErrorHandler() {
        ConnectorsProperties.Kafka.WebhookRetryProperties props = kafkaconfig.getWebhookRetry();

        BackOff backoff = new FixedBackOff(props.getInitialBackoffMs(), props.getMaxBackoffMs());

        return new DefaultErrorHandler(
                    (consumerRecord, exception) -> {
                        log.error("Error handling message", exception);
                        var eventLog = createOrUpdateEventLog(consumerRecord);
                        if (eventLog.getAttemptCount() < getMaxAttempts() - 1) {
                            log.warn("Retry attempt {} for event {}: {}", eventLog.getAttemptCount(), consumerRecord.key(), exception.getMessage());
                            } else {
                            eventLog = eventLogRepository.updateStatus(
                                eventLog.getId(),
                                EventLogStatus.FAILED,
                                 "Max retries exceeded: " + exception.getMessage()
                               );
                            sendToDlq(consumerRecord);
                          }
                    },
                    backoff
                );
        }

    private EventLog createOrUpdateEventLog(ConsumerRecord<?, ?> record) {
        return eventLogRepository.findById(UUID.fromString(record.key().toString())).map(log -> {
            log = eventLogRepository.incrementAttempt(log.getId());
            return log.toBuilder()
                              .status(EventLogStatus.PENDING)
                              .errorMessage(null)
                              .build();
         }).orElseGet(() -> {
            var newLog = EventLog.builder()
                              .id(UUID.randomUUID())
                              .subscriptionId(UUID.fromString(record.key().toString()))
                              .destination(record.topic())
                              .payload(record.value() != null ? record.value().toString() : null)
                              .attemptCount(1)
                              .status(EventLogStatus.PENDING)
                              .build();
            eventLogRepository.create(newLog);
            return newLog;
         });
    }

    private int getMaxAttempts() {
        return kafkaconfig.getWebhookRetry().getMaxAttempts();
    }

    private void sendToDlq(ConsumerRecord<?, ?> record) {
        String dlqTopic = kafkaconfig.getDlqTopic();
        log.warn("Sending message to DLQ topic: {}", dlqTopic);
        kafkaTemplate.send(dlqTopic, record.key().toString(), record.value() != null ? record.value().toString() : null);
    }
}
