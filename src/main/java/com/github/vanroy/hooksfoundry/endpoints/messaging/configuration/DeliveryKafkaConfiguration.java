package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import com.github.vanroy.hooksfoundry.domain.exceptions.NonRetryableDeliveryException;
import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.retrytopic.RetryTopicConfiguration;
import org.springframework.kafka.retrytopic.RetryTopicConfigurationBuilder;
import org.springframework.kafka.retrytopic.RetryTopicConfigurationSupport;
import org.springframework.kafka.retrytopic.RetryTopicSchedulerWrapper;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

/**
 * Internal delivery bus with non-blocking retries (SQS-like):
 * <pre>
 * deliveries ──fail──► deliveries-retry-&lt;delay&gt; … ──exhausted / permanent──► deliveries-dlt
 * </pre>
 * Each retry topic partition is paused until its head record is due, so no consumer thread
 * sleeps and a failing endpoint never delays deliveries to other subscriptions.
 */
@EnableKafka
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DeliveryProperties.class)
public class DeliveryKafkaConfiguration extends RetryTopicConfigurationSupport {

    public static final String LISTENER_CONTAINER_FACTORY = "deliveryListenerContainerFactory";
    public static final String KAFKA_TEMPLATE = "deliveryKafkaTemplate";

    private final DeliveryProperties properties;

    public DeliveryKafkaConfiguration(DeliveryProperties properties) {
        this.properties = properties;
    }

    @Bean
    ProducerFactory<String, String> deliveryProducerFactory() {
        Map<String, Object> props = clientProps();
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.putIfAbsent(ProducerConfig.ACKS_CONFIG, "all");
        props.putIfAbsent(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        return new DefaultKafkaProducerFactory<>(props);
    }

    @Bean(KAFKA_TEMPLATE)
    KafkaTemplate<String, String> deliveryKafkaTemplate(
            @Qualifier("deliveryProducerFactory") ProducerFactory<String, String> producerFactory) {
        return new KafkaTemplate<>(producerFactory);
    }

    @Bean
    ConsumerFactory<String, String> deliveryConsumerFactory() {
        Map<String, Object> props = clientProps();
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.putIfAbsent(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        return new DefaultKafkaConsumerFactory<>(props);
    }

    @Bean(LISTENER_CONTAINER_FACTORY)
    ConcurrentKafkaListenerContainerFactory<String, String> deliveryListenerContainerFactory(
            @Qualifier("deliveryConsumerFactory") ConsumerFactory<String, String> consumerFactory) {
        var factory = new ConcurrentKafkaListenerContainerFactory<String, String>();
        factory.setConsumerFactory(consumerFactory);
        factory.setConcurrency(properties.getConcurrency());
        return factory;
    }

    @Bean
    KafkaAdmin deliveryKafkaAdmin() {
        return new KafkaAdmin(clientProps());
    }

    @Bean
    NewTopic deliveriesTopic() {
        return TopicBuilder.name(properties.getTopic())
                .partitions(properties.getPartitions())
                .replicas(properties.getReplicationFactor())
                .build();
    }

    @Bean
    RetryTopicConfiguration deliveryRetryTopicConfiguration(
            @Qualifier(KAFKA_TEMPLATE) KafkaTemplate<String, String> template) {
        DeliveryProperties.Retry retry = properties.getRetry();
        return RetryTopicConfigurationBuilder.newInstance()
                .includeTopic(properties.getTopic())
                .maxAttempts(retry.getMaxAttempts())
                // Deterministic tier delays (topic per delay); per-message jitter is added by JitteredBackOffHeaders
                .exponentialBackoff(retry.getInitialInterval().toMillis(), retry.getMultiplier(),
                        retry.getMaxInterval().toMillis())
                // Tiers capped at max-interval share one topic instead of one topic each
                .useSingleTopicForSameIntervals()
                .autoCreateTopics(true, properties.getPartitions(), properties.getReplicationFactor())
                .notRetryOn(NonRetryableDeliveryException.class)
                .traversingCauses()
                .listenerFactory(LISTENER_CONTAINER_FACTORY)
                .concurrency(properties.getConcurrency())
                .dltHandlerMethod("deliveryListener", "onDeadLetter")
                .create(template);
    }

    /** Resumes paused retry partitions when their head record becomes due. */
    @Bean
    RetryTopicSchedulerWrapper retryTopicSchedulerWrapper() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("delivery-retry-");
        return new RetryTopicSchedulerWrapper(scheduler);
    }

    @Override
    protected void configureCustomizers(CustomizersConfigurer customizers) {
        JitteredBackOffHeaders jitter = new JitteredBackOffHeaders(properties.getRetry(), Clock.systemUTC());
        customizers.customizeDeadLetterPublishingRecoverer(recoverer -> recoverer.addHeadersFunction(jitter));
    }

    private Map<String, Object> clientProps() {
        Map<String, Object> props = new HashMap<>(properties.getProperties());
        props.put(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, properties.requireServers());
        props.put(CommonClientConfigs.GROUP_ID_CONFIG, properties.getGroupId());
        return props;
    }
}
