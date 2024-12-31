package com.github.vanroy.hooksfoundry.endpoints.messaging;

import com.github.vanroy.hooksfoundry.domain.models.InputEvent;
import com.github.vanroy.hooksfoundry.domain.usecases.ProcessInputEventUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.messaging.handler.annotation.Headers;
import org.springframework.stereotype.Service;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.FixedBackOff;

import java.io.IOException;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class KafkaTopicListener implements MessageListener<String, String> {

    private final ProcessInputEventUseCase processUseCase;

    @Bean
    public DefaultErrorHandler errorHandler() {
        BackOff fixedBackOff = new FixedBackOff(500, 1);
        return new DefaultErrorHandler((consumerRecord, exception) -> {
            log.error("Couldn't process message: {}", consumerRecord.value().toString(), exception);
        }, fixedBackOff);
    }

    //  org. apache. kafka. clients. CommonClientConfigs. METADATA_MAX_AGE_CONFIG

//    @KafkaListener(id = "id", topicPattern = "orders", concurrency = "10"/*,  contentTypeConverter = "cloudEventMessageConverter"*/)
  //  public void listener(@Payload CloudEvent event, @Headers Map<String, Object> headers) { //, @Headers MessageHeaders rawHeaders) {
//    @Override
    public void onMessage(ConsumerRecord<String, String> data) {
        try {
            var inputEvent = toJsonFormat(data.value());
            this.processUseCase.execute(inputEvent);
        } catch (IOException e) {
            log.error("Invalid event format, not match with CloudEvent", e);
        }
    }

    private InputEvent toJsonFormat(String event) throws IOException {
        /*var jsonEvent = EventFormatProvider
                .getInstance()
                .resolveFormat(ContentType.JSON)
                .serialize(event);
        */
        return InputEvent.of(event.getBytes());
    }


/*
    private static final Pattern JSON_CONTENT_TYPE_PATTERN = Pattern.compile("^(application|text)\\/([a-zA-Z]+\\+)?json(;.*)*$");
    static boolean dataIsJsonContentType(String contentType) {
        // If content type, spec states that we should assume is json
        return contentType == null || JSON_CONTENT_TYPE_PATTERN.matcher(contentType).matches();
    }

    private String handleData(CloudEvent inputEvent) {

        if(dataIsJsonContentType(inputEvent.getDataContentType())&& inputEvent.getData() != null) {
            return new String(inputEvent.getData().toBytes());
        }
        return "";
    }*/
}
