package com.github.vanroy.hooksfoundry.endpoints.messaging.configuration;

import com.github.vanroy.hooksfoundry.endpoints.messaging.KafkaTopicListener;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.CommonClientConfigs;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.BeanRegistrar;
import org.springframework.beans.factory.BeanRegistry;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.ContainerProperties;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Import(KafkaConfiguration.KafkaRegistrar.class)
@Configuration(proxyBeanMethods = false)
public class KafkaConfiguration {

    @RequiredArgsConstructor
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

             config.forEach(properties -> {

                 registry.registerBean(ConcurrentMessageListenerContainer.class, spec -> {
                     spec.supplier(context -> {

                         ContainerProperties containerProps = properties.topicPattern != null ?
                                 new ContainerProperties(Pattern.compile(properties.topicPattern)) :
                                 new ContainerProperties(properties.topics != null ? properties.topics.toArray(new String[0]) : new String[0]);

                         containerProps.setMessageListener(context.bean(KafkaTopicListener.class));

                         DefaultKafkaConsumerFactory<String, String> cf =
                                 new DefaultKafkaConsumerFactory<>(consumerProps(),
                                         new StringDeserializer(),
                                         new StringDeserializer()
                                 );


                         return new ConcurrentMessageListenerContainer<>(cf, containerProps);


                     });
                  });

              });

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



    /*
    @Bean
    KafkaContainerFactory kafkaContainerFactory(KafkaTopicListener listener) {
        return new KafkaContainerFactory(listener);
    }

    @Bean
    KafkaContainerPostProcessor kafkaContainerPostProcessor(Environment env) {
        return new KafkaContainerPostProcessor(env);
    }

 */
}
