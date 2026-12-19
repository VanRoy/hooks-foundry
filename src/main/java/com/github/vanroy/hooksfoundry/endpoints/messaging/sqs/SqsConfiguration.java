package com.github.vanroy.hooksfoundry.endpoints.messaging.sqs;

import com.github.vanroy.hooksfoundry.endpoints.messaging.InboundProcessor;
import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.ConnectorsProperties;
import org.springframework.beans.factory.BeanRegistrar;
import org.springframework.beans.factory.BeanRegistry;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import software.amazon.awssdk.services.sqs.SqsClient;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One {@link SqsConnectorRunner} per {@code hooks-foundry.connectors.sqs} entry.
 */
@Import(SqsConfiguration.SqsRegistrar.class)
@Configuration(proxyBeanMethods = false)
public class SqsConfiguration {

    public static class SqsRegistrar implements BeanRegistrar {

        @Override
        public void register(BeanRegistry registry, Environment environment) {
            List<ConnectorsProperties.Sqs> connectors = Binder.get(environment)
                    .bind("hooks-foundry.connectors.sqs", Bindable.listOf(ConnectorsProperties.Sqs.class))
                    .orElse(List.of());

            Set<String> names = new HashSet<>();
            for (ConnectorsProperties.Sqs properties : connectors) {
                String name = properties.requireName();
                properties.requireQueueUrl();
                if (!names.add(name)) {
                    throw new IllegalStateException("Duplicate SQS connector name: " + name);
                }
                String clientBean = "sqsClient-" + name;
                registry.registerBean(clientBean, SqsClient.class, spec -> spec.supplier(context ->
                        SqsClientFactory.create(properties, properties.getSslBundle() == null ? null
                                : context.bean(SslBundles.class).getBundle(properties.getSslBundle()))));
                registry.registerBean("sqsConnector-" + name, SqsConnectorRunner.class, spec -> spec.supplier(context ->
                        new SqsConnectorRunner(properties, context.bean(clientBean, SqsClient.class),
                                context.bean(InboundProcessor.class))));
            }
        }
    }
}
