package com.github.vanroy.hooksfoundry.endpoints.messaging.azure.storagequeue;

import com.azure.storage.queue.QueueClient;
import com.azure.storage.queue.QueueClientBuilder;
import com.azure.storage.queue.QueueMessageEncoding;
import com.github.vanroy.hooksfoundry.endpoints.messaging.InboundProcessor;
import com.github.vanroy.hooksfoundry.endpoints.messaging.azure.AzureCredentials;
import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.ConnectorsProperties;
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
 * One {@link StorageQueueConnectorRunner} per {@code hooks-foundry.connectors.storage-queue} entry. No Azure
 * client is created when there is none.
 */
@Import(StorageQueueConfiguration.StorageQueueRegistrar.class)
@Configuration(proxyBeanMethods = false)
public class StorageQueueConfiguration {

    public static class StorageQueueRegistrar implements BeanRegistrar {

        @Override
        public void register(BeanRegistry registry, Environment environment) {
            List<ConnectorsProperties.StorageQueue> connectors = Binder.get(environment)
                    .bind("hooks-foundry.connectors.storage-queue", Bindable.listOf(ConnectorsProperties.StorageQueue.class))
                    .orElse(List.of());

            Set<String> names = new HashSet<>();
            for (ConnectorsProperties.StorageQueue properties : connectors) {
                String name = properties.requireName();
                boolean byUrl = properties.getQueueUrl() != null;
                boolean byConnectionString = properties.getConnectionString() != null && properties.getQueue() != null;
                if (byUrl == byConnectionString) {
                    throw new IllegalStateException("hooks-foundry.connectors.storage-queue[" + name
                            + "]: either queue-url, or connection-string and queue, are required");
                }
                if (!names.add(name)) {
                    throw new IllegalStateException("Duplicate storage queue connector name: " + name);
                }
                registry.registerBean("storageQueueConnector-" + name, StorageQueueConnectorRunner.class,
                        spec -> spec.supplier(context -> new StorageQueueConnectorRunner(properties,
                                client(properties, false), client(properties, true),
                                context.bean(InboundProcessor.class))));
            }
        }
    }

    /** The connector's queue, or its poison queue (same storage account). */
    static QueueClient client(ConnectorsProperties.StorageQueue properties, boolean poison) {
        QueueClientBuilder builder = new QueueClientBuilder().messageEncoding(
                properties.getMessageEncoding() == ConnectorsProperties.StorageQueue.MessageEncoding.BASE64
                        ? QueueMessageEncoding.BASE64 : QueueMessageEncoding.NONE);
        String queueUrl = properties.getQueueUrl();
        if (queueUrl != null) {
            String url = trimSlash(queueUrl);
            String queueName = url.substring(url.lastIndexOf('/') + 1);
            builder.endpoint(poison ? url.substring(0, url.lastIndexOf('/') + 1) + poisonQueue(properties, queueName) : url)
                    .credential(AzureCredentials.create(properties.getManagedIdentityClientId()));
        } else {
            String queueName = Objects.requireNonNull(properties.getQueue());
            builder.connectionString(Objects.requireNonNull(properties.getConnectionString()))
                    .queueName(poison ? poisonQueue(properties, queueName) : queueName);
        }
        return builder.buildClient();
    }

    private static String poisonQueue(ConnectorsProperties.StorageQueue properties, String queueName) {
        String configured = properties.getPoisonQueue();
        return configured != null ? configured : queueName + "-poison";
    }

    private static String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
