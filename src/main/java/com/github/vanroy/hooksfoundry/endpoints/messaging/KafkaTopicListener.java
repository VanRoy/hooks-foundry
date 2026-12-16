package com.github.vanroy.hooksfoundry.endpoints.messaging;

import com.github.vanroy.hooksfoundry.domain.models.InputEvent;
import com.github.vanroy.hooksfoundry.domain.usecases.ProcessInputEventUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Service;

import java.io.IOException;

/**
 * Ingest stage entry point, shared by every connector container.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KafkaTopicListener implements MessageListener<String, byte[]> {

    private final ProcessInputEventUseCase processUseCase;

    /**
     * Fallback without acknowledgment; the container runs with AckMode.MANUAL
     * and invokes the overload receiving the {@link Acknowledgment} instead.
     */
    @Override
    public void onMessage(ConsumerRecord<String, byte[]> data) {
        process(data);
    }

    @Override
    public void onMessage(ConsumerRecord<String, byte[]> data, @Nullable Acknowledgment acknowledgment) {
        process(data);
        if (acknowledgment != null) {
            acknowledgment.acknowledge();
        }
    }

    private void process(ConsumerRecord<String, byte[]> data) {
        InputEvent inputEvent;
        try {
            if (data.value() == null) {
                throw new IOException("Empty record value");
            }
            inputEvent = InputEvent.of(data.value());
        } catch (IOException e) {
            throw new UnprocessableInputException("Input record is not valid JSON: " + e.getMessage(), e);
        }
        // Stable source id: event ids derived from it stay the same if this record is re-processed
        // (the timestamp guards against offsets being reused after a topic is recreated)
        String sourceId = data.topic() + "/" + data.partition() + "/" + data.offset() + "/" + data.timestamp();
        this.processUseCase.execute(inputEvent, sourceId);
    }
}
