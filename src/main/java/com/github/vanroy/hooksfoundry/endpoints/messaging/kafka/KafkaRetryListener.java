package com.github.vanroy.hooksfoundry.endpoints.messaging.kafka;

import com.github.vanroy.hooksfoundry.adapters.messaging.DeliveryCodec;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.DeliveryResult;
import com.github.vanroy.hooksfoundry.endpoints.messaging.InboundProcessor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.listener.KafkaBackoffException;
import org.springframework.kafka.listener.ListenerContainerPauseService;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.kafka.listener.MessageListenerContainer;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Consumes the retry topics. A record not yet due pauses its partition until then (the error
 * handler seeks it back without counting a failure); a due record is attempted again and, if it
 * fails transiently, rescheduled on the next tier.
 */
@Slf4j
class KafkaRetryListener implements MessageListener<String, String> {

    private final InboundProcessor processor;
    private final KafkaRetryTopics retryTopics;
    private final ListenerContainerPauseService pauseService;
    private @Nullable MessageListenerContainer container;

    KafkaRetryListener(InboundProcessor processor, KafkaRetryTopics retryTopics,
                       ListenerContainerPauseService pauseService) {
        this.processor = processor;
        this.retryTopics = retryTopics;
        this.pauseService = pauseService;
    }

    void setContainer(MessageListenerContainer container) {
        this.container = container;
    }

    @Override
    public void onMessage(ConsumerRecord<String, String> record) {
        long dueAt = KafkaRetryTopics.longHeader(record.headers(), KafkaRetryTopics.DUE_AT_HEADER, 0);
        Duration wait = retryTopics.untilDue(dueAt);
        if (!wait.isZero()) {
            MessageListenerContainer container = Objects.requireNonNull(this.container, "container");
            TopicPartition partition = new TopicPartition(record.topic(), record.partition());
            pauseService.pausePartition(container, partition, wait);
            String listenerId = container.getListenerId();
            throw new KafkaBackoffException("Retry not due yet: " + partition + " paused for " + wait,
                    partition, listenerId == null ? "delivery-retry" : listenerId, dueAt);
        }

        Delivery delivery;
        try {
            delivery = DeliveryCodec.decode(Objects.requireNonNullElse(record.value(), ""));
        } catch (IllegalArgumentException e) {
            log.error("Dropping malformed retry record {}-{}@{}", record.topic(), record.partition(), record.offset(), e);
            return;
        }
        int attempt = (int) KafkaRetryTopics.longHeader(record.headers(), KafkaRetryTopics.ATTEMPT_HEADER, 2);
        DeliveryResult result = processor.processDelivery(delivery, attempt);
        retryTopics.schedule(List.of(result), attempt);
    }
}
