package com.github.vanroy.hooksfoundry.endpoints.messaging.servicebus;

import com.azure.core.credential.TokenCredential;
import com.azure.messaging.servicebus.ServiceBusClientBuilder;
import com.azure.messaging.servicebus.administration.ServiceBusAdministrationClient;
import com.azure.messaging.servicebus.administration.ServiceBusAdministrationClientBuilder;
import com.azure.messaging.servicebus.models.ServiceBusReceiveMode;
import com.github.vanroy.hooksfoundry.endpoints.messaging.InboundProcessor;
import com.github.vanroy.hooksfoundry.endpoints.messaging.azure.AzureCredentials;
import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.ConnectorsProperties;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanRegistrar;
import org.springframework.beans.factory.BeanRegistry;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * One {@link ServiceBusConnectorRunner} per {@code hooks-foundry.connectors.service-bus} entry. No Azure
 * client is created when there is none.
 */
@Import(ServiceBusConfiguration.ServiceBusRegistrar.class)
@Configuration(proxyBeanMethods = false)
public class ServiceBusConfiguration {

    public static class ServiceBusRegistrar implements BeanRegistrar {

        @Override
        public void register(BeanRegistry registry, Environment environment) {
            List<ConnectorsProperties.ServiceBus> connectors = Binder.get(environment)
                    .bind("hooks-foundry.connectors.service-bus", Bindable.listOf(ConnectorsProperties.ServiceBus.class))
                    .orElse(List.of());

            Set<String> names = new HashSet<>();
            for (ConnectorsProperties.ServiceBus properties : connectors) {
                String name = properties.requireName();
                properties.requireQueue();
                if ((properties.getNamespace() == null) == (properties.getConnectionString() == null)) {
                    throw new IllegalStateException("hooks-foundry.connectors.service-bus[" + name
                            + "]: exactly one of namespace and connection-string is required");
                }
                if (!names.add(name)) {
                    throw new IllegalStateException("Duplicate Service Bus connector name: " + name);
                }
                registry.registerBean("serviceBusConnector-" + name, ServiceBusConnectorRunner.class,
                        spec -> spec.supplier(context -> create(properties, context.bean(InboundProcessor.class))));
            }
        }
    }

    static ServiceBusConnectorRunner create(ConnectorsProperties.ServiceBus properties, InboundProcessor processor) {
        String queue = properties.requireQueue();
        TokenCredential credential = properties.getConnectionString() == null
                ? AzureCredentials.create(properties.getManagedIdentityClientId()) : null;
        // Clients built from one builder share its connection: required by transactions spanning sender and receiver
        ServiceBusClientBuilder builder = new ServiceBusClientBuilder();
        if (credential != null) {
            builder.credential(Objects.requireNonNull(properties.getNamespace()), credential);
        } else {
            builder.connectionString(Objects.requireNonNull(properties.getConnectionString()));
        }
        return new ServiceBusConnectorRunner(properties,
                builder.sender().queueName(queue).buildClient(),
                runner -> builder.processor()
                        .queueName(queue)
                        .receiveMode(ServiceBusReceiveMode.PEEK_LOCK)
                        .disableAutoComplete()
                        .maxConcurrentCalls(properties.getConcurrency())
                        .prefetchCount(properties.getPrefetch())
                        .maxAutoLockRenewDuration(properties.getMaxLockRenewDuration())
                        .processMessage(runner::onMessage)
                        .processError(runner::onError)
                        .buildProcessorClient(),
                administration(properties, credential),
                processor);
    }

    private static @Nullable ServiceBusAdministrationClient administration(ConnectorsProperties.ServiceBus properties,
                                                                           @Nullable TokenCredential credential) {
        try {
            ServiceBusAdministrationClientBuilder builder = new ServiceBusAdministrationClientBuilder();
            if (credential != null) {
                builder.credential(Objects.requireNonNull(properties.getNamespace()), credential);
            } else {
                builder.connectionString(Objects.requireNonNull(properties.getConnectionString()));
            }
            return builder.buildClient();
        } catch (RuntimeException | LinkageError e) {
            // A connection string it cannot use, or the native image, which lacks the metadata of this client
            // (MissingReflectionRegistrationError): the queue is just not checked at startup
            LoggerFactory.getLogger(ServiceBusConfiguration.class).info(
                    "Service Bus connector {}: the queue settings will not be checked: {}", properties.getName(), e.toString());
            return null;
        }
    }
}
