package com.github.vanroy.hooksfoundry.endpoints.messaging.kafka;

import com.github.vanroy.hooksfoundry.endpoints.messaging.InboundProcessor;
import com.github.vanroy.hooksfoundry.endpoints.messaging.UnprocessableInputException;
import com.github.vanroy.hooksfoundry.endpoints.messaging.input.CloudEventsBinaryMode;
import com.github.vanroy.hooksfoundry.endpoints.messaging.input.InputFormat;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.kafka.support.Acknowledgment;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ingest entry point of one Kafka connector: deliveries are stored and attempted while the record is
 * being consumed, then the record is acknowledged. Failed deliveries are retried from the delivery log,
 * so the partition is never blocked by a failing endpoint.
 */
public class KafkaTopicListener implements MessageListener<String, byte[]> {

    private final String connector;
    private final InputFormat format;
    private final InboundProcessor processor;

    public KafkaTopicListener(String connector, InputFormat format, InboundProcessor processor) {
        this.connector = connector;
        this.format = format;
        this.processor = processor;
    }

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
        byte[] value = data.value();
        if (format == InputFormat.CLOUDEVENTS) {
            Map<String, String> headers = headers(data);
            if (CloudEventsBinaryMode.isBinary(headers)) {
                value = CloudEventsBinaryMode.toStructured(headers, value);
            }
        }
        if (value == null) {
            throw new UnprocessableInputException("Empty record value", null);
        }
        // Stable transport id: event ids derived from it stay the same if this record is re-processed
        // (the timestamp guards against offsets being reused after a topic is recreated)
        String transportId = data.topic() + "/" + data.partition() + "/" + data.offset() + "/" + data.timestamp();
        processor.processEvent(connector, format, value, transportId);
    }

    /** Last value wins when a header is repeated; headers without a value are skipped. */
    private static Map<String, String> headers(ConsumerRecord<String, byte[]> data) {
        Map<String, String> headers = new LinkedHashMap<>();
        for (Header header : data.headers()) {
            if (header.value() != null) {
                headers.put(header.key(), new String(header.value(), StandardCharsets.UTF_8));
            }
        }
        return headers;
    }
}
