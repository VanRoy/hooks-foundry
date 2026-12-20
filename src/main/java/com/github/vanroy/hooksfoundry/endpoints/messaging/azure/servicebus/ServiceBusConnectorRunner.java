package com.github.vanroy.hooksfoundry.endpoints.messaging.azure.servicebus;

import com.azure.core.exception.ResourceNotFoundException;
import com.azure.messaging.servicebus.ServiceBusErrorContext;
import com.azure.messaging.servicebus.ServiceBusProcessorClient;
import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
import com.azure.messaging.servicebus.ServiceBusReceivedMessageContext;
import com.azure.messaging.servicebus.administration.ServiceBusAdministrationClient;
import com.azure.messaging.servicebus.administration.models.QueueProperties;
import com.azure.messaging.servicebus.models.DeadLetterOptions;
import com.github.vanroy.hooksfoundry.endpoints.messaging.InboundProcessor;
import com.github.vanroy.hooksfoundry.endpoints.messaging.UnprocessableInputException;
import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.ConnectorsProperties;
import com.jayway.jsonpath.JsonPathException;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.SmartLifecycle;

import java.time.Duration;
import java.util.function.Function;

/**
 * Consumes one Service Bus queue. The message is the unit of work: its deliveries are stored and
 * attempted while it is locked (the processor renews the lock), then it is completed. Failed deliveries
 * are retried from the delivery log, so the connector only needs to listen to the queue.
 * <p>
 * Messages that can never be processed go to the queue's dead-letter subqueue; those failing for
 * unexpected reasons (database down) are abandoned, until the queue's {@code maxDeliveryCount}
 * dead-letters them.
 */
@Slf4j
public class ServiceBusConnectorRunner implements SmartLifecycle {

    /** Pause before abandoning a message whose processing failed unexpectedly, so it is not redelivered in a tight loop. */
    private static final Duration FAILURE_BACKOFF = Duration.ofSeconds(5);

    private final String name;
    private final String queue;
    private final InboundProcessor processor;
    private final ConnectorsProperties.ServiceBus properties;
    private final ServiceBusProcessorClient client;
    private final @Nullable ServiceBusAdministrationClient administration;

    /**
     * @param clientFactory builds the processor client for the given message and error handlers
     */
    public ServiceBusConnectorRunner(ConnectorsProperties.ServiceBus properties,
                                     Function<ServiceBusConnectorRunner, ServiceBusProcessorClient> clientFactory,
                                     @Nullable ServiceBusAdministrationClient administration,
                                     InboundProcessor processor) {
        this.name = properties.requireName();
        this.queue = properties.requireQueue();
        this.properties = properties;
        this.administration = administration;
        this.processor = processor;
        this.client = clientFactory.apply(this);
    }

    // ---------- lifecycle ----------

    @Override
    public void start() {
        checkQueue();
        client.start();
        log.info("Service Bus connector {} started on queue {} ({} concurrent messages)",
                name, queue, properties.getConcurrency());
    }

    @Override
    public void stop() {
        client.close();
        log.info("Service Bus connector {} stopped", name);
    }

    @Override
    public boolean isRunning() {
        return client.isRunning();
    }

    // ---------- consumption ----------

    void onMessage(ServiceBusReceivedMessageContext context) {
        ServiceBusReceivedMessage message = context.getMessage();
        try {
            processor.processEvent(name, properties.getFormat(), message.getBody().toBytes(),
                    name + "/" + message.getMessageId());
            context.complete();
        } catch (UnprocessableInputException | JsonPathException e) {
            log.error("Service Bus connector {}: message {} can never be processed; dead-lettered",
                    name, message.getMessageId(), e);
            context.deadLetter(new DeadLetterOptions()
                    .setDeadLetterReason("Unprocessable")
                    .setDeadLetterErrorDescription(truncate(String.valueOf(e.getMessage()))));
        } catch (RuntimeException e) {
            // Database down, transaction failure, ...: received again, up to the queue's maxDeliveryCount
            log.error("Service Bus connector {}: processing of message {} failed, it will be received again",
                    name, message.getMessageId(), e);
            sleep(FAILURE_BACKOFF);
            context.abandon();
        }
    }

    void onError(ServiceBusErrorContext context) {
        log.warn("Service Bus connector {}: {} error on {}: {}", name, context.getErrorSource(),
                context.getEntityPath(), context.getException().getMessage());
    }

    /** Fails fast on a missing queue; rejects session queues. Needs Manage rights. */
    private void checkQueue() {
        if (administration == null) {
            return;
        }
        QueueProperties queueProperties;
        try {
            queueProperties = administration.getQueue(queue);
        } catch (ResourceNotFoundException e) {
            throw new IllegalStateException("Service Bus connector " + name + ": queue " + queue + " does not exist", e);
        } catch (RuntimeException | LinkageError e) {
            log.info("Service Bus connector {}: cannot read the properties of queue {} (Manage rights needed), "
                    + "not checked: {}", name, queue, e.getMessage());
            return;
        }
        if (Boolean.TRUE.equals(queueProperties.isSessionRequired())) {
            throw new IllegalStateException("Service Bus connector " + name + ": queue " + queue
                    + " requires sessions, which are not supported");
        }
    }

    /** Keeps the dead-letter description short: it is a message property, and Service Bus limits their size. */
    private static String truncate(String value) {
        return value.length() <= 1024 ? value : value.substring(0, 1024);
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
