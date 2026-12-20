package com.github.vanroy.hooksfoundry.endpoints.messaging.servicebus;

import com.azure.core.exception.ResourceNotFoundException;
import com.azure.core.util.BinaryData;
import com.azure.messaging.servicebus.ServiceBusErrorContext;
import com.azure.messaging.servicebus.ServiceBusMessage;
import com.azure.messaging.servicebus.ServiceBusProcessorClient;
import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
import com.azure.messaging.servicebus.ServiceBusReceivedMessageContext;
import com.azure.messaging.servicebus.ServiceBusSenderClient;
import com.azure.messaging.servicebus.ServiceBusTransactionContext;
import com.azure.messaging.servicebus.administration.ServiceBusAdministrationClient;
import com.azure.messaging.servicebus.administration.models.QueueProperties;
import com.azure.messaging.servicebus.models.CompleteOptions;
import com.azure.messaging.servicebus.models.DeadLetterOptions;
import com.github.vanroy.hooksfoundry.adapters.messaging.DeliveryCodec;
import com.github.vanroy.hooksfoundry.adapters.messaging.ReplayTarget;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.DeliveryResult;
import com.github.vanroy.hooksfoundry.endpoints.messaging.InboundProcessor;
import com.github.vanroy.hooksfoundry.endpoints.messaging.RetryDelays;
import com.github.vanroy.hooksfoundry.endpoints.messaging.UnprocessableInputException;
import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.ConnectorsProperties;
import com.jayway.jsonpath.JsonPathException;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.SmartLifecycle;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Consumes one Service Bus queue. The message is the unit of work: its deliveries are attempted
 * while it is locked (the processor renews the lock), then it is completed. When some deliveries
 * must be retried, a copy is scheduled for the retry delay, in the same transaction that completes
 * the original: Service Bus cannot hide a message like SQS does. Deliveries finished by an earlier
 * attempt are skipped, so only the failing subscriptions are attempted again.
 * <p>
 * The attempt number travels with the copies ({@value #ATTEMPT_PROPERTY}), and their source id
 * ({@value #SOURCE_ID_PROPERTY}) keeps event ids stable. Messages that can never be processed go to
 * the queue's dead-letter subqueue; those failing for unexpected reasons (database down) are
 * abandoned, until the queue's {@code maxDeliveryCount} dead-letters them.
 */
@Slf4j
public class ServiceBusConnectorRunner implements SmartLifecycle, ReplayTarget {

    /** Application property marking a single delivery (a replay, or the retry of one) rather than an input event. */
    static final String KIND_PROPERTY = "hf-kind";
    static final String KIND_DELIVERY = "delivery";
    static final String ATTEMPT_PROPERTY = "hf-attempt";
    static final String SOURCE_ID_PROPERTY = "hf-source-message-id";
    /** Upper bound of a retry delay, whatever a destination asks with Retry-After. */
    static final Duration MAX_RETRY_DELAY = Duration.ofHours(12);
    /** Pause before abandoning a message whose processing failed unexpectedly, so it is not redelivered in a tight loop. */
    private static final Duration FAILURE_BACKOFF = Duration.ofSeconds(5);

    private final String name;
    private final String queue;
    private final InboundProcessor processor;
    private final RetryDelays delays;
    private final ConnectorsProperties.ServiceBus properties;
    private final ServiceBusSenderClient sender;
    private final ServiceBusProcessorClient client;
    private final @Nullable ServiceBusAdministrationClient administration;

    /**
     * @param clientFactory builds the processor client for the given message and error handlers; it must
     *                      share the sender's connection (same {@code ServiceBusClientBuilder}), as the
     *                      transactions span both
     */
    public ServiceBusConnectorRunner(ConnectorsProperties.ServiceBus properties, ServiceBusSenderClient sender,
                                     Function<ServiceBusConnectorRunner, ServiceBusProcessorClient> clientFactory,
                                     @Nullable ServiceBusAdministrationClient administration,
                                     InboundProcessor processor) {
        this.name = properties.requireName();
        this.queue = properties.requireQueue();
        this.properties = properties;
        this.sender = sender;
        this.administration = administration;
        this.processor = processor;
        this.delays = processor.retryDelays();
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
        sender.close();
        log.info("Service Bus connector {} stopped", name);
    }

    @Override
    public boolean isRunning() {
        return client.isRunning();
    }

    // ---------- replay ----------

    @Override
    public boolean handles(@Nullable String connector) {
        return name.equals(connector);
    }

    @Override
    public void enqueue(Delivery delivery) {
        ServiceBusMessage message = new ServiceBusMessage(BinaryData.fromString(DeliveryCodec.encode(delivery)))
                .setContentType("application/json");
        message.getApplicationProperties().put(KIND_PROPERTY, KIND_DELIVERY);
        sender.sendMessage(message);
    }

    // ---------- consumption ----------

    void onMessage(ServiceBusReceivedMessageContext context) {
        ServiceBusReceivedMessage message = context.getMessage();
        int attempt = attempt(message);
        try {
            List<DeliveryResult> results = isDelivery(message)
                    ? List.of(processor.processDelivery(decodeDelivery(message), attempt))
                    : processor.processEvent(name, properties.getFormat(), message.getBody().toBytes(),
                    name + "/" + sourceId(message), attempt);

            long delay = -1;
            for (DeliveryResult result : results) {
                if (result.needsRetry()) {
                    delay = Math.max(delay, delays.nextDelayMillis(attempt, result.retryAfter(), MAX_RETRY_DELAY.toMillis()));
                }
            }
            if (delay < 0) {
                context.complete();
            } else {
                log.info("Service Bus connector {}: message {} (attempt {}) retried in {}ms",
                        name, message.getMessageId(), attempt, delay);
                reschedule(context, attempt + 1, Duration.ofMillis(delay));
            }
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

    /** Schedules the copy of the message for the next attempt and completes the original, atomically. */
    private void reschedule(ServiceBusReceivedMessageContext context, int nextAttempt, Duration delay) {
        ServiceBusReceivedMessage message = context.getMessage();
        ServiceBusMessage copy = new ServiceBusMessage(message)
                // A new id: duplicate detection must not drop the copy
                .setMessageId(UUID.randomUUID().toString());
        copy.getApplicationProperties().put(ATTEMPT_PROPERTY, nextAttempt);
        copy.getApplicationProperties().put(SOURCE_ID_PROPERTY, sourceId(message));

        ServiceBusTransactionContext transaction = sender.createTransaction();
        try {
            sender.scheduleMessage(copy, OffsetDateTime.now(ZoneOffset.UTC).plus(delay), transaction);
            context.complete(new CompleteOptions().setTransactionContext(transaction));
            sender.commitTransaction(transaction);
        } catch (RuntimeException e) {
            try {
                sender.rollbackTransaction(transaction);
            } catch (RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            throw e;
        }
    }

    private Delivery decodeDelivery(ServiceBusReceivedMessage message) {
        try {
            return DeliveryCodec.decode(message.getBody().toString());
        } catch (IllegalArgumentException e) {
            throw new UnprocessableInputException(e.getMessage() == null ? "Malformed delivery" : e.getMessage(), e);
        }
    }

    /** Fails fast on a missing queue; warns about settings that defeat the retry schedule. Needs Manage rights. */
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
        // Each attempt is a new message: the TTL only has to outlive the longest single delay
        long longestDelay = delays.upperBoundMillis(Math.max(1, delays.maxAttempts() - 1));
        Duration ttl = queueProperties.getDefaultMessageTimeToLive();
        if (ttl != null && ttl.toMillis() < longestDelay) {
            log.warn("Service Bus connector {}: the queue's message time to live ({}) is shorter than a retry delay "
                    + "({}): retries may expire before they are attempted", name, ttl, Duration.ofMillis(longestDelay));
        }
    }

    private static boolean isDelivery(ServiceBusReceivedMessage message) {
        return KIND_DELIVERY.equals(String.valueOf(message.getApplicationProperties().get(KIND_PROPERTY)));
    }

    /** Attempts are counted by the copies: redeliveries after a failure repeat the same attempt. */
    static int attempt(ServiceBusReceivedMessage message) {
        Object value = message.getApplicationProperties().get(ATTEMPT_PROPERTY);
        if (value == null) {
            return 1;
        }
        try {
            return Math.max(1, Integer.parseInt(String.valueOf(value)));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    /** Id of the message originally received, carried by its copies. */
    private static String sourceId(ServiceBusReceivedMessage message) {
        Object value = message.getApplicationProperties().get(SOURCE_ID_PROPERTY);
        return value != null ? String.valueOf(value) : String.valueOf(message.getMessageId());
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
