package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;

@RequiredArgsConstructor
public class KafkaContainerPostProcessor
    implements BeanDefinitionRegistryPostProcessor
{

    private final Environment environment;

    //      private final ConnectorsProperties connectorsProperties;
    //   private final KafkaTopicListener listener;

    @Override
    public void postProcessBeanDefinitionRegistry(
        BeanDefinitionRegistry registry
    ) throws BeansException {
        Binder binder = Binder.get(environment);
        List<ConnectorsProperties.Kafka> config = binder
            .bind(
                "hooks-foundry.connectors.kafka",
                Bindable.listOf(ConnectorsProperties.Kafka.class)
            )
            .get();

        config
            .stream()
            .map(c -> kafkaContainer(c))
            .forEach(bdf ->
                registry.registerBeanDefinition(
                    "Kafka" + UUID.randomUUID(),
                    bdf
                )
            );
    }

    private BeanDefinition kafkaContainer(
        ConnectorsProperties.Kafka properties
    ) {
        /*
        ContainerProperties containerProps = properties.getTopicPattern() != null ?
                new ContainerProperties(Pattern.compile(properties.getTopicPattern())) :
                new ContainerProperties(properties.getTopics().toArray(new String[0]));

        containerProps.setMessageListener(listener);

        DefaultKafkaConsumerFactory<String, CloudEvent> cf =
                new DefaultKafkaConsumerFactory<>(consumerProps(),
                        new StringDeserializer(),
                        new CloudEventDeserializer()
                );

*/
        return BeanDefinitionBuilder.genericBeanDefinition(
            ConcurrentMessageListenerContainer.class
        )
            .setFactoryMethodOnBean("getObject", "kafkaContainerFactory")
            // .addPropertyValue("concurrency", properties.getConcurrency())//addConstructorArgValue()
            .getBeanDefinition();
    }

    private Map<String, Object> consumerProps() {
        return Map.of(
            CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG,
            "localhost:9092",
            CommonClientConfigs.GROUP_ID_CONFIG,
            "hooks-foundry",
            ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
            "earliest",
            "partition.assignment.strategy",
            "org.apache.kafka.clients.consumer.RoundRobinAssignor",
            "metadata.max.age.ms",
            1000
        );
    }
}
