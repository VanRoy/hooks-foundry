package com.github.vanroy.hooksfoundry.endpoints.messaging;

import com.github.vanroy.hooksfoundry.domain.models.InputEvent;
import com.github.vanroy.hooksfoundry.domain.usecases.ProcessInputEventUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Service;

import java.io.IOException;

@Slf4j
@Service
@RequiredArgsConstructor
public class KafkaTopicListener implements MessageListener<String, byte[]> {

    private final ProcessInputEventUseCase processUseCase;

      @Override
    public void onMessage(ConsumerRecord<String, byte[]> data) {
        try {
             InputEvent inputEvent = InputEvent.of(data.value());
            this.processUseCase.execute(inputEvent);
            log.info("Successfully processed webhook event: {}", inputEvent.getJsonNode());
           } catch (Exception e) {
            log.error("Error processing message: {}", e.getMessage(), e);
            throw new RuntimeException(e);
           }
        }

      @Override
    public void onMessage(ConsumerRecord<String, byte[]> data, Acknowledgment acknowledgment) {
        try {
            InputEvent inputEvent = InputEvent.of(data.value());
            this.processUseCase.execute(inputEvent);
            acknowledgment.acknowledge();
            log.info("Successfully processed webhook event: {}", inputEvent.getJsonNode());
           } catch (Exception e) {
            log.error("Error processing message: {}", e.getMessage(), e);
            throw new RuntimeException(e);
           }
        }
}
