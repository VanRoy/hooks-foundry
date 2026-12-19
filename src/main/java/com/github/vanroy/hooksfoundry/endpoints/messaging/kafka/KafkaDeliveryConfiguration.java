package com.github.vanroy.hooksfoundry.endpoints.messaging.kafka;

import com.github.vanroy.hooksfoundry.endpoints.messaging.InboundProcessor;
import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.DeliveryProperties;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerContainerPauseService;
import org.springframework.kafka.listener.SeekUtils;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.backoff.ExponentialBackOff;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

/**
 * Retry topics of the Kafka connectors' deliveries, on the cluster of {@code hooks-foundry.delivery.kafka}.
 * Only present when Kafka connectors are configured.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@Conditional(KafkaConnectors.Configured.class)
public class KafkaDeliveryConfiguration {

    static final String RETRY_CONTAINER = "deliveryRetryContainer";

    private final DeliveryProperties.Kafka properties;

    public KafkaDeliveryConfiguration(DeliveryProperties properties) {
        this.properties = properties.getKafka();
    }

    @Bean
    KafkaTemplate<String, String> deliveryRetryKafkaTemplate() {
        Map<String, Object> props = clientProps();
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.putIfAbsent(ProducerConfig.ACKS_CONFIG, "all");
        props.putIfAbsent(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        return new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(props));
    }

    @Bean
    KafkaRetryTopics kafkaRetryTopics(@Qualifier("deliveryRetryKafkaTemplate") KafkaTemplate<String, String> template,
                                      InboundProcessor processor, Environment environment) {
        return new KafkaRetryTopics(template, processor.retryDelays(), properties.getRetryTopicPrefix(),
                KafkaConnectors.names(environment), Clock.systemUTC());
    }

    @Bean
    KafkaAdmin deliveryKafkaAdmin() {
        return new KafkaAdmin(clientProps());
    }

    @Bean
    KafkaAdmin.NewTopics deliveryRetryTopics(KafkaRetryTopics retryTopics) {
        return new KafkaAdmin.NewTopics(retryTopics.topics().stream()
                .map(topic -> TopicBuilder.name(topic)
                        .partitions(properties.getPartitions())
                        .replicas(properties.getReplicationFactor())
                        .build())
                .toArray(NewTopic[]::new));
    }

    /** Resumes paused retry partitions when their head record becomes due. */
    @Bean
    ThreadPoolTaskScheduler deliveryRetryScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("delivery-retry-");
        return scheduler;
    }

    @Bean(RETRY_CONTAINER)
    ConcurrentMessageListenerContainer<String, String> deliveryRetryContainer(
            KafkaRetryTopics retryTopics, InboundProcessor processor,
            @Qualifier("deliveryRetryScheduler") ThreadPoolTaskScheduler scheduler) {
        Map<String, Object> props = clientProps();
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.putIfAbsent(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.putIfAbsent(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, KafkaConfiguration.DEFAULT_MAX_POLL_RECORDS);

        KafkaRetryListener listener = new KafkaRetryListener(processor, retryTopics,
                new ListenerContainerPauseService(null, scheduler));
        ContainerProperties containerProps = new ContainerProperties(retryTopics.topics().toArray(String[]::new));
        containerProps.setGroupId(properties.getGroupId());
        containerProps.setMessageListener(listener);
        containerProps.setAckMode(ContainerProperties.AckMode.RECORD);

        var container = new ConcurrentMessageListenerContainer<>(new DefaultKafkaConsumerFactory<String, String>(props),
                containerProps);
        container.setBeanName(RETRY_CONTAINER);
        container.setConcurrency(properties.getConcurrency());
        container.setCommonErrorHandler(retryErrorHandler());
        listener.setContainer(container);
        return container;
    }

    /**
     * A record not yet due is sought back without counting as a failure. Unexpected errors (database
     * down) are retried in place for up to an hour, then the record is dropped: its delivery stays
     * RETRYING in the log, from where it can be replayed.
     */
    private static DefaultErrorHandler retryErrorHandler() {
        ExponentialBackOff backOff = new ExponentialBackOff(1_000, 2.0);
        backOff.setMaxInterval(60_000);
        backOff.setMaxElapsedTime(3_600_000);
        return new DefaultErrorHandler((record, exception) -> {
            if (SeekUtils.isBackoffException(exception)) {
                // Not a failure: rethrowing keeps the record in the seeks, so it is consumed once due
                throw new KafkaException("Retry record not due yet", exception);
            }
            log.error("Dropping retry record {}-{}@{} after repeated failures",
                    record.topic(), record.partition(), record.offset(), exception);
        }, backOff);
    }

    private Map<String, Object> clientProps() {
        Map<String, Object> props = new HashMap<>(properties.getProperties());
        props.put(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, properties.requireServers());
        return props;
    }
}
