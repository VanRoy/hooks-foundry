package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import com.github.vanroy.hooksfoundry.endpoints.messaging.KafkaTopicListener;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;

@RequiredArgsConstructor
public class KafkaContainerFactory {

    private final KafkaTopicListener listener;

    public Integer getConcurrency() {
        return concurrency;
    }

    public void setConcurrency(Integer concurrency) {
        this.concurrency = concurrency;
    }

    private Integer concurrency;

    public ConcurrentMessageListenerContainer getObject() throws Exception {
        return null;
    }

}
