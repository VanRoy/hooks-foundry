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
import org.springframework.beans.factory.BeanRegistrar;
import org.springframework.beans.factory.BeanRegistry;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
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
import java.util.List;
import java.util.Map;

/**
 * Retry topics of the Kafka connectors' deliveries, on the cluster of {@code hooks-foundry.delivery.kafka}.
 * Only present when Kafka connectors are configured.
 * <p>
 * Registered by a {@link BeanRegistrar}, decided at runtime: a {@code @Conditional} would be evaluated
 * once when the native image is built, against the packaged configuration, and freeze the Kafka beans in.
 */
@Slf4j
@Import(KafkaDeliveryConfiguration.KafkaDeliveryRegistrar.class)
@Configuration(proxyBeanMethods = false)
public class KafkaDeliveryConfiguration {

    static final String RETRY_CONTAINER = "deliveryRetryContainer";
    static final String RETRY_TEMPLATE = "deliveryRetryKafkaTemplate";
    static final String RETRY_SCHEDULER = "deliveryRetryScheduler";

    public static class KafkaDeliveryRegistrar implements BeanRegistrar {

        @Override
        public void register(BeanRegistry registry, Environment environment) {
            if (KafkaConnectors.bind(environment).isEmpty()) {
                return;
            }
            List<String> connectors = KafkaConnectors.names(environment);

            registry.registerBean(RETRY_TEMPLATE, KafkaTemplate.class, spec -> spec.supplier(context ->
                    retryKafkaTemplate(context.bean(DeliveryProperties.class).getKafka())));
            registry.registerBean("kafkaRetryTopics", KafkaRetryTopics.class, spec -> spec.supplier(context -> {
                @SuppressWarnings("unchecked")
                KafkaTemplate<String, String> template = context.bean(RETRY_TEMPLATE, KafkaTemplate.class);
                return new KafkaRetryTopics(template, context.bean(InboundProcessor.class).retryDelays(),
                        context.bean(DeliveryProperties.class).getKafka().getRetryTopicPrefix(), connectors,
                        Clock.systemUTC());
            }));
            registry.registerBean("deliveryKafkaAdmin", KafkaAdmin.class, spec -> spec.supplier(context ->
                    new KafkaAdmin(clientProps(context.bean(DeliveryProperties.class).getKafka()))));
            registry.registerBean("deliveryRetryTopics", KafkaAdmin.NewTopics.class, spec -> spec.supplier(context ->
                    retryTopics(context.bean(KafkaRetryTopics.class), context.bean(DeliveryProperties.class).getKafka())));
            registry.registerBean(RETRY_SCHEDULER, ThreadPoolTaskScheduler.class, spec -> spec.supplier(context ->
                    retryScheduler()));
            registry.registerBean(RETRY_CONTAINER, ConcurrentMessageListenerContainer.class, spec -> spec.supplier(context ->
                    retryContainer(context.bean(DeliveryProperties.class).getKafka(), context.bean(KafkaRetryTopics.class),
                            context.bean(InboundProcessor.class),
                            context.bean(RETRY_SCHEDULER, ThreadPoolTaskScheduler.class))));
        }
    }

    static KafkaTemplate<String, String> retryKafkaTemplate(DeliveryProperties.Kafka properties) {
        Map<String, Object> props = clientProps(properties);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.putIfAbsent(ProducerConfig.ACKS_CONFIG, "all");
        props.putIfAbsent(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        return new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(props));
    }

    static KafkaAdmin.NewTopics retryTopics(KafkaRetryTopics retryTopics, DeliveryProperties.Kafka properties) {
        return new KafkaAdmin.NewTopics(retryTopics.topics().stream()
                .map(topic -> TopicBuilder.name(topic)
                        .partitions(properties.getPartitions())
                        .replicas(properties.getReplicationFactor())
                        .build())
                .toArray(NewTopic[]::new));
    }

    /** Resumes paused retry partitions when their head record becomes due. */
    static ThreadPoolTaskScheduler retryScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("delivery-retry-");
        return scheduler;
    }

    static ConcurrentMessageListenerContainer<String, String> retryContainer(
            DeliveryProperties.Kafka properties, KafkaRetryTopics retryTopics, InboundProcessor processor,
            ThreadPoolTaskScheduler scheduler) {
        Map<String, Object> props = clientProps(properties);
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

    private static Map<String, Object> clientProps(DeliveryProperties.Kafka properties) {
        Map<String, Object> props = new HashMap<>(properties.getProperties());
        props.put(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, properties.requireServers());
        return props;
    }
}
