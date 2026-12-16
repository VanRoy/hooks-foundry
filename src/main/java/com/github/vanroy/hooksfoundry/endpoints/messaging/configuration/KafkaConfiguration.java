package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import com.github.vanroy.hooksfoundry.endpoints.messaging.KafkaTopicListener;
import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.BeanRegistrar;
import org.springframework.beans.factory.BeanRegistry;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ContainerProperties;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Import(KafkaConfiguration.KafkaRegistrar.class)
@Configuration(proxyBeanMethods = false)
public class KafkaConfiguration {

    public static class KafkaRegistrar implements BeanRegistrar {

        @Override
        public void register(BeanRegistry registry, Environment environment) {

            Binder binder = Binder.get(environment);
            List<ConnectorsProperties.Kafka> config = binder
                    .bind(
                            "hooks-foundry.connectors.kafka",
                            Bindable.listOf(ConnectorsProperties.Kafka.class)
                    )
                    .get();

            for (int i = 0; i < config.size(); i++) {
                ConnectorsProperties.Kafka properties = config.get(i);
                if (properties.getServers() == null) {
                    throw new IllegalStateException(
                            "hooks-foundry.connectors.kafka[" + i + "].servers is required");
                }
                String suffix = properties.getName() != null ? properties.getName() : String.valueOf(i);

                String templateBeanName = "kafkaTemplate-" + suffix;
                // Only used to forward raw input records to the connector's DLQ
                registry.registerBean(templateBeanName, KafkaTemplate.class, spec -> spec.supplier(context ->
                        new KafkaTemplate<String, byte[]>(
                                new DefaultKafkaProducerFactory<>(producerProps(properties)))));

                String beanName = "kafkaConnectorContainer-" + suffix;
                registry.registerBean(beanName, ConcurrentMessageListenerContainer.class, spec -> {
                    spec.supplier(context -> {

                        String topicPattern = properties.getTopicPattern();
                        List<String> topics = properties.getTopics();
                        ContainerProperties containerProps = topicPattern != null ?
                                new ContainerProperties(Pattern.compile(topicPattern)) :
                                new ContainerProperties(topics != null
                                        ? topics.toArray(new String[0])
                                        : new String[0]);

                        containerProps.setMessageListener(context.bean(KafkaTopicListener.class));
                        containerProps.setAckMode(ContainerProperties.AckMode.MANUAL);

                        DefaultKafkaConsumerFactory<String, byte[]> cf =
                                new DefaultKafkaConsumerFactory<>(consumerProps(properties),
                                        new StringDeserializer(),
                                        new ByteArrayDeserializer()
                                );

                        ConcurrentMessageListenerContainer<String, byte[]> container =
                                new ConcurrentMessageListenerContainer<>(cf, containerProps);
                        container.setConcurrency(properties.getConcurrency());
                        @SuppressWarnings("unchecked")
                        KafkaTemplate<String, byte[]> dlqTemplate =
                                context.bean(templateBeanName, KafkaTemplate.class);
                        container.setCommonErrorHandler(IngestErrorHandlerFactory.create(properties, dlqTemplate));
                        return container;
                    });
                });
            }
        }

        private Map<String, Object> producerProps(ConnectorsProperties.Kafka properties) {
            Map<String, Object> props = new HashMap<>(properties.getProperties());
            props.put(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, requireServers(properties));
            props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
            props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class);
            return props;
        }

        private Map<String, Object> consumerProps(ConnectorsProperties.Kafka properties) {
            // Defaults first: the connector's own client properties win
            Map<String, Object> props = new HashMap<>();
            props.put(CommonClientConfigs.GROUP_ID_CONFIG,
                    properties.getName() != null ? "hooks-foundry-" + properties.getName() : "hooks-foundry");
            props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
            props.put(ConsumerConfig.PARTITION_ASSIGNMENT_STRATEGY_CONFIG,
                    "org.apache.kafka.clients.consumer.CooperativeStickyAssignor");
            props.putAll(properties.getProperties());
            props.put(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, requireServers(properties));
            return props;
        }

        private static String requireServers(ConnectorsProperties.Kafka properties) {
            String servers = properties.getServers();
            if (servers == null) {
                throw new IllegalStateException("Kafka connector servers are required");
            }
            return servers;
        }

    }
}