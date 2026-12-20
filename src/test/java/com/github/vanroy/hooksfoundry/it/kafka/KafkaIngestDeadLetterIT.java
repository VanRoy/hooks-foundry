package com.github.vanroy.hooksfoundry.it.kafka;

import com.github.vanroy.hooksfoundry.it.support.AbstractIntegrationTest;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Kafka ingest stage: poison input (unparseable or empty records) is dead-lettered to the ingest DLQ topic
 * without retries, and never reaches the delivery log.
 */
class KafkaIngestDeadLetterIT extends AbstractIntegrationTest {

    private static final String INGEST_DLQ = "hooks-foundry.ingest-dlq";

    @Test
    void shouldDeadLetterUnparseableMessage() {
        String key = UUID.randomUUID().toString();
        String payload = "this is not json " + key;

        ConsumerRecord<String, String> dlqRecord = awaitIngestDeadLetter(key,
                () -> publishRaw(key, payload.getBytes(StandardCharsets.UTF_8)));

        assertThat(dlqRecord.value()).isEqualTo(payload);
        assertThat(dlqRecord.headers().lastHeader("kafka_dlt-exception-fqcn")).isNotNull();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM event WHERE payload = ?", Long.class, payload))
                .isZero();
    }

    @Test
    void shouldDeadLetterTombstone() {
        // A record without value (as a compacted topic's tombstone) carries no event
        String key = UUID.randomUUID().toString();

        ConsumerRecord<String, String> dlqRecord = awaitIngestDeadLetter(key, () -> publishRaw(key, null));

        assertThat(dlqRecord.value()).isNull();
        assertThat(dlqRecord.headers().lastHeader("kafka_dlt-exception-fqcn")).isNotNull();
    }

    /** Publishes, then waits for the single ingest dead letter with this key. */
    private ConsumerRecord<String, String> awaitIngestDeadLetter(String key, Runnable publish) {
        try (KafkaConsumer<String, String> dlqConsumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092",
                ConsumerConfig.GROUP_ID_CONFIG, "dead-letter-it-" + key,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class))) {
            dlqConsumer.subscribe(List.of(INGEST_DLQ));

            publish.run();

            List<ConsumerRecord<String, String>> dlqRecords = new ArrayList<>();
            Awaitility.await()
                    .atMost(60, TimeUnit.SECONDS)
                    .untilAsserted(() -> {
                        dlqConsumer.poll(Duration.ofMillis(500)).forEach(r -> {
                            if (key.equals(r.key())) {
                                dlqRecords.add(r);
                            }
                        });
                        assertThat(dlqRecords).hasSize(1);
                    });
            return dlqRecords.get(0);
        }
    }

    private void publishRaw(String key, byte @Nullable [] value) {
        try (KafkaProducer<String, byte[]> producer = new KafkaProducer<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092",
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class))) {
            producer.send(new ProducerRecord<>("orders", key, value)).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to publish test record", e);
        }
    }
}
