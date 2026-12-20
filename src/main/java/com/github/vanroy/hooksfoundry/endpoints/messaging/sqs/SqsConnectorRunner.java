package com.github.vanroy.hooksfoundry.endpoints.messaging.sqs;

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
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageBatchRequestEntry;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueDoesNotExistException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Consumes one SQS queue. The message is the unit of work: its deliveries are attempted while it is
 * held, then it is deleted, or, when some deliveries must be retried, hidden for the retry delay
 * (visibility timeout) and received again then. Deliveries finished by an earlier receive are
 * skipped, so only the failing subscriptions are attempted again.
 * <p>
 * While a message is processed, its visibility is extended every third of the timeout so that a large
 * fan-out to slow endpoints never makes it visible to another consumer.
 */
@Slf4j
public class SqsConnectorRunner implements SmartLifecycle, ReplayTarget {

    /** Message attribute marking a single delivery (replay) rather than an input event. */
    static final String KIND_ATTRIBUTE = "hf-kind";
    static final String KIND_DELIVERY = "delivery";
    /** SQS limit: a message cannot stay invisible longer than 12h after it was received. */
    static final Duration MAX_VISIBILITY = Duration.ofHours(12);
    private static final Duration VISIBILITY_MARGIN = Duration.ofMinutes(1);
    private static final Pattern MAX_RECEIVE_COUNT = Pattern.compile("\"maxReceiveCount\"\\s*:\\s*\"?(\\d+)");

    private final String name;
    private final ConnectorsProperties.Sqs properties;
    private final String queueUrl;
    private final SqsClient sqs;
    private final InboundProcessor processor;
    private final RetryDelays delays;
    private final boolean fifo;

    private final Map<String, InFlight> inFlight = new ConcurrentHashMap<>();
    private final List<Thread> pollers = new ArrayList<>();
    private @Nullable ScheduledExecutorService heartbeat;
    private volatile boolean running;

    public SqsConnectorRunner(ConnectorsProperties.Sqs properties, SqsClient sqs, InboundProcessor processor) {
        this.name = properties.requireName();
        this.queueUrl = properties.requireQueueUrl();
        this.properties = properties;
        this.sqs = sqs;
        this.processor = processor;
        this.delays = processor.retryDelays();
        this.fifo = queueUrl.endsWith(".fifo");
        if (Duration.ofMillis(delays.upperBoundMillis(delays.maxAttempts())).compareTo(MAX_VISIBILITY) > 0) {
            throw new IllegalStateException("hooks-foundry.delivery.retry.max-interval (+ jitter) exceeds the "
                    + "12h SQS visibility limit, used by SQS connector " + name);
        }
        if (properties.getMaxMessages() < 1 || properties.getMaxMessages() > 10) {
            throw new IllegalStateException("hooks-foundry.connectors.sqs[" + name + "].max-messages must be 1 to 10");
        }
    }

    // ---------- lifecycle ----------

    @Override
    public synchronized void start() {
        checkQueue();
        running = true;
        // Every third of the timeout: a slow or failed extension still leaves a second chance before it expires.
        // A platform thread: its timing must not depend on the virtual thread scheduler being available.
        long period = Math.max(1000, properties.getVisibilityTimeout().toMillis() / 3);
        ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("sqs-" + name + "-heartbeat").factory());
        heartbeat.scheduleWithFixedDelay(this::extendVisibility, period, period, TimeUnit.MILLISECONDS);
        this.heartbeat = heartbeat;
        for (int i = 0; i < properties.getConcurrency(); i++) {
            pollers.add(Thread.ofVirtual().name("sqs-" + name + "-" + i).start(this::poll));
        }
        log.info("SQS connector {} started on {} ({} pollers)", name, queueUrl, properties.getConcurrency());
    }

    @Override
    public void stop(Runnable callback) {
        running = false;
        // Pollers finish their current long poll and messages; wait off the caller's thread
        Thread.ofVirtual().name("sqs-" + name + "-stop").start(() -> {
            try {
                stop();
            } finally {
                callback.run();
            }
        });
    }

    @Override
    public synchronized void stop() {
        running = false;
        for (Thread poller : pollers) {
            try {
                poller.join(properties.getWaitTime().plus(properties.getVisibilityTimeout()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        pollers.clear();
        if (heartbeat != null) {
            heartbeat.shutdownNow();
            heartbeat = null;
        }
        log.info("SQS connector {} stopped", name);
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    // ---------- replay ----------

    @Override
    public boolean handles(@Nullable String connector) {
        return name.equals(connector);
    }

    @Override
    public void enqueue(Delivery delivery) {
        sqs.sendMessage(request -> {
            request.queueUrl(queueUrl)
                    .messageBody(DeliveryCodec.encode(delivery))
                    .messageAttributes(Map.of(KIND_ATTRIBUTE, stringAttribute(KIND_DELIVERY)))
                    // Fair queues: a subscription replaying a lot doesn't hold back the others
                    .messageGroupId(delivery.subscriptionId().toString());
            if (fifo) {
                request.messageDeduplicationId(delivery.eventId() + "-" + System.currentTimeMillis());
            }
        });
    }

    // ---------- consumption ----------

    private void poll() {
        while (running) {
            List<Message> messages;
            try {
                messages = sqs.receiveMessage(request -> request
                        .queueUrl(queueUrl)
                        .maxNumberOfMessages(properties.getMaxMessages())
                        .waitTimeSeconds((int) properties.getWaitTime().toSeconds())
                        .visibilityTimeout((int) properties.getVisibilityTimeout().toSeconds())
                        .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT)
                        .messageAttributeNames(KIND_ATTRIBUTE)).messages();
            } catch (SdkException e) {
                if (running) {
                    log.warn("SQS connector {}: receive failed, retrying in 5s: {}", name, e.getMessage());
                    sleep(Duration.ofSeconds(5));
                }
                continue;
            }
            if (messages.isEmpty()) {
                continue;
            }
            if (!running) {
                // Shutting down: hand them back right away rather than after the visibility timeout
                messages.forEach(m -> changeVisibility(m, Duration.ZERO));
                return;
            }
            processBatch(messages);
        }
    }

    private void processBatch(List<Message> messages) {
        List<Message> toDelete = new ArrayList<>(messages.size());
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Boolean>> futures = messages.stream()
                    .map(message -> executor.submit(() -> process(message)))
                    .toList();
            for (int i = 0; i < messages.size(); i++) {
                try {
                    if (futures.get(i).get()) {
                        toDelete.add(messages.get(i));
                    }
                } catch (ExecutionException e) {
                    log.error("SQS connector {}: unexpected failure processing {}", name, messages.get(i).messageId(),
                            e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        delete(toDelete);
    }

    /** @return whether the message is done with and must be deleted */
    private boolean process(Message message) {
        InFlight entry = new InFlight(message.receiptHandle(), Instant.now());
        inFlight.put(message.messageId(), entry);
        try {
            int attempt = receiveCount(message);
            List<DeliveryResult> results = isDelivery(message)
                    ? List.of(processor.processDelivery(decodeDelivery(message), attempt))
                    : processor.processEvent(name, properties.getFormat(),
                    message.body().getBytes(StandardCharsets.UTF_8), message.messageId(), attempt);

            long delay = -1;
            long cap = MAX_VISIBILITY.minus(Duration.between(entry.receivedAt, Instant.now()))
                    .minus(VISIBILITY_MARGIN).toMillis();
            for (DeliveryResult result : results) {
                if (result.needsRetry()) {
                    delay = Math.max(delay, delays.nextDelayMillis(attempt, result.retryAfter(), cap));
                }
            }
            entry.finish();
            if (delay < 0) {
                return true;
            }
            log.info("SQS connector {}: message {} (attempt {}) retried in {}ms", name, message.messageId(),
                    attempt, delay);
            changeVisibility(message, Duration.ofMillis(delay));
            return false;
        } catch (UnprocessableInputException | JsonPathException e) {
            entry.finish();
            return deadLetter(message, e);
        } catch (RuntimeException e) {
            // Database down, ...: the message becomes visible again after its visibility timeout
            entry.finish();
            log.error("SQS connector {}: processing of message {} failed, it will be received again",
                    name, message.messageId(), e);
            return false;
        } finally {
            inFlight.remove(message.messageId());
        }
    }

    private Delivery decodeDelivery(Message message) {
        try {
            return DeliveryCodec.decode(message.body());
        } catch (IllegalArgumentException e) {
            throw new UnprocessableInputException(e.getMessage() == null ? "Malformed delivery" : e.getMessage(), e);
        }
    }

    /** @return whether the message must be deleted (copied to the configured dead-letter queue) */
    private boolean deadLetter(Message message, RuntimeException cause) {
        String dlq = properties.getDlqQueueUrl();
        if (dlq == null) {
            log.error("SQS connector {}: message {} can never be processed; left for the queue's redrive policy",
                    name, message.messageId(), cause);
            return false;
        }
        log.error("SQS connector {}: message {} can never be processed; moved to {}",
                name, message.messageId(), dlq, cause);
        Map<String, MessageAttributeValue> attributes = new HashMap<>(message.messageAttributes());
        attributes.put("hf-error", stringAttribute(String.valueOf(cause.getMessage())));
        attributes.put("hf-source-message-id", stringAttribute(message.messageId()));
        try {
            sqs.sendMessage(request -> {
                request.queueUrl(dlq).messageBody(message.body()).messageAttributes(attributes);
                if (dlq.endsWith(".fifo")) {
                    request.messageGroupId(name).messageDeduplicationId(message.messageId());
                }
            });
            return true;
        } catch (SdkException e) {
            log.error("SQS connector {}: could not move message {} to {}", name, message.messageId(), dlq, e);
            return false;
        }
    }

    private void extendVisibility() {
        int seconds = (int) properties.getVisibilityTimeout().toSeconds();
        inFlight.values().forEach(entry -> entry.ifProcessing(() -> {
            try {
                sqs.changeMessageVisibility(request -> request
                        .queueUrl(queueUrl).receiptHandle(entry.receiptHandle).visibilityTimeout(seconds));
            } catch (RuntimeException e) {
                // Never let it escape: a periodic task that throws is never run again
                log.warn("SQS connector {}: could not extend visibility: {}", name, e.getMessage());
            }
        }));
    }

    private void changeVisibility(Message message, Duration visibility) {
        long seconds = Math.min(MAX_VISIBILITY.toSeconds(), (visibility.toMillis() + 999) / 1000);
        try {
            sqs.changeMessageVisibility(request -> request
                    .queueUrl(queueUrl).receiptHandle(message.receiptHandle()).visibilityTimeout((int) seconds));
        } catch (SdkException e) {
            // It becomes visible after its current visibility timeout instead
            log.warn("SQS connector {}: could not change visibility of {}: {}", name, message.messageId(), e.getMessage());
        }
    }

    private void delete(List<Message> messages) {
        for (int from = 0; from < messages.size(); from += 10) {
            List<DeleteMessageBatchRequestEntry> entries = messages.subList(from, Math.min(from + 10, messages.size()))
                    .stream()
                    .map(m -> DeleteMessageBatchRequestEntry.builder()
                            .id(UUID.randomUUID().toString()).receiptHandle(m.receiptHandle()).build())
                    .toList();
            try {
                var response = sqs.deleteMessageBatch(request -> request.queueUrl(queueUrl).entries(entries));
                // A failed delete only means a redelivery: its deliveries are finished and will be skipped
                response.failed().forEach(f -> log.warn("SQS connector {}: delete failed: {}", name, f.message()));
            } catch (SdkException e) {
                log.warn("SQS connector {}: delete failed: {}", name, e.getMessage());
            }
        }
    }

    /** Fails fast on a missing queue; warns about settings that defeat the retry schedule. */
    private void checkQueue() {
        Map<QueueAttributeName, String> attributes;
        try {
            attributes = sqs.getQueueAttributes(request -> request.queueUrl(queueUrl).attributeNames(
                    QueueAttributeName.REDRIVE_POLICY, QueueAttributeName.MESSAGE_RETENTION_PERIOD)).attributes();
        } catch (QueueDoesNotExistException e) {
            throw new IllegalStateException("SQS connector " + name + ": queue " + queueUrl + " does not exist", e);
        } catch (SdkException e) {
            log.warn("SQS connector {}: cannot read the attributes of {}: {}", name, queueUrl, e.getMessage());
            return;
        }
        String redrive = attributes.get(QueueAttributeName.REDRIVE_POLICY);
        if (redrive == null) {
            log.warn("SQS connector {}: queue has no redrive policy; messages failing for unexpected reasons "
                    + "are received again until their retention period ends", name);
        } else {
            var count = MAX_RECEIVE_COUNT.matcher(redrive);
            if (count.find() && Integer.parseInt(count.group(1)) <= delays.maxAttempts()) {
                log.warn("SQS connector {}: the redrive policy's maxReceiveCount ({}) should be above "
                                + "hooks-foundry.delivery.retry.max-attempts ({}), or messages are moved to the "
                                + "dead-letter queue before their retries are exhausted",
                        name, count.group(1), delays.maxAttempts());
            }
        }
        String retention = attributes.get(QueueAttributeName.MESSAGE_RETENTION_PERIOD);
        long schedule = 0;
        for (int attempt = 1; attempt < delays.maxAttempts(); attempt++) {
            schedule += delays.upperBoundMillis(attempt);
        }
        if (retention != null && Duration.ofSeconds(Long.parseLong(retention)).toMillis() < schedule) {
            log.warn("SQS connector {}: the queue retention ({}s) is shorter than the retry schedule ({}): "
                    + "messages may expire before their retries are exhausted", name, retention, Duration.ofMillis(schedule));
        }
    }

    private static boolean isDelivery(Message message) {
        MessageAttributeValue kind = message.messageAttributes().get(KIND_ATTRIBUTE);
        return kind != null && KIND_DELIVERY.equals(kind.stringValue());
    }

    private static int receiveCount(Message message) {
        String count = message.attributes().get(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT);
        try {
            return count == null ? 1 : Integer.parseInt(count);
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static MessageAttributeValue stringAttribute(String value) {
        return MessageAttributeValue.builder().dataType("String").stringValue(value).build();
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * A message being processed. Finishing it and extending its visibility are mutually exclusive:
     * the heartbeat must never overwrite the retry delay set right after processing.
     */
    private static final class InFlight {
        final String receiptHandle;
        final Instant receivedAt;
        private boolean finished;

        InFlight(String receiptHandle, Instant receivedAt) {
            this.receiptHandle = receiptHandle;
            this.receivedAt = receivedAt;
        }

        synchronized void finish() {
            finished = true;
        }

        synchronized void ifProcessing(Runnable action) {
            if (!finished) {
                action.run();
            }
        }
    }
}
