package com.github.vanroy.hooksfoundry.endpoints.messaging.aws;

import com.github.vanroy.hooksfoundry.endpoints.messaging.InboundProcessor;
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
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueDoesNotExistException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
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

/**
 * Consumes one SQS queue. The message is the unit of work: its deliveries are stored and attempted while
 * it is held, then it is deleted; failed deliveries are retried from the delivery log, so the connector
 * only needs to receive, delete and change the visibility of messages.
 * <p>
 * While a message is processed, its visibility is extended every third of the timeout so that a large
 * fan-out to slow endpoints never makes it visible to another consumer.
 */
@Slf4j
public class SqsConnectorRunner implements SmartLifecycle {

    private final String name;
    private final ConnectorsProperties.Sqs properties;
    private final String queueUrl;
    private final SqsClient sqs;
    private final InboundProcessor processor;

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
                        .messageAttributeNames("All")).messages();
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
        InFlight entry = new InFlight(message.receiptHandle());
        inFlight.put(message.messageId(), entry);
        try {
            processor.processEvent(name, properties.getFormat(), message.body().getBytes(StandardCharsets.UTF_8),
                    message.messageId());
            entry.finish();
            return true;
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
        try {
            sqs.changeMessageVisibility(request -> request
                    .queueUrl(queueUrl).receiptHandle(message.receiptHandle())
                    .visibilityTimeout((int) visibility.toSeconds()));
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
                // A failed delete only means a redelivery: its deliveries already exist and are not attempted again
                response.failed().forEach(f -> log.warn("SQS connector {}: delete failed: {}", name, f.message()));
            } catch (SdkException e) {
                log.warn("SQS connector {}: delete failed: {}", name, e.getMessage());
            }
        }
    }

    /** Fails fast on a missing queue; warns when unprocessable messages would be received forever. */
    private void checkQueue() {
        Map<QueueAttributeName, String> attributes;
        try {
            attributes = sqs.getQueueAttributes(request -> request.queueUrl(queueUrl)
                    .attributeNames(QueueAttributeName.REDRIVE_POLICY)).attributes();
        } catch (QueueDoesNotExistException e) {
            throw new IllegalStateException("SQS connector " + name + ": queue " + queueUrl + " does not exist", e);
        } catch (SdkException e) {
            log.warn("SQS connector {}: cannot read the attributes of {}: {}", name, queueUrl, e.getMessage());
            return;
        }
        if (attributes.get(QueueAttributeName.REDRIVE_POLICY) == null && properties.getDlqQueueUrl() == null) {
            log.warn("SQS connector {}: queue has no redrive policy; messages failing for unexpected reasons "
                    + "are received again until their retention period ends", name);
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
     * the heartbeat must never extend a message that is being deleted.
     */
    private static final class InFlight {
        final String receiptHandle;
        private boolean finished;

        InFlight(String receiptHandle) {
            this.receiptHandle = receiptHandle;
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
