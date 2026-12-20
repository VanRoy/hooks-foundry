package com.github.vanroy.hooksfoundry.endpoints.messaging.azure.storagequeue;

import com.azure.storage.queue.QueueClient;
import com.azure.storage.queue.models.QueueErrorCode;
import com.azure.storage.queue.models.QueueMessageItem;
import com.azure.storage.queue.models.QueueStorageException;
import com.github.vanroy.hooksfoundry.endpoints.messaging.InboundProcessor;
import com.github.vanroy.hooksfoundry.endpoints.messaging.UnprocessableInputException;
import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.ConnectorsProperties;
import com.jayway.jsonpath.JsonPathException;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.SmartLifecycle;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Consumes one Azure Storage queue, the same way as an SQS queue: the message is the unit of work,
 * deleted once its deliveries are stored and attempted; failed deliveries are retried from the delivery
 * log. While a message is processed, its visibility is extended every third of the timeout.
 * <p>
 * Storage queues have no dead-letter queue: messages that can never be processed, or that keep failing
 * for unexpected reasons (database down), are moved to the poison queue.
 */
@Slf4j
public class StorageQueueConnectorRunner implements SmartLifecycle {

    /** Storage queue limit on the visibility timeout. */
    static final Duration MAX_VISIBILITY = Duration.ofDays(7);

    private final String name;
    private final ConnectorsProperties.StorageQueue properties;
    private final QueueClient queue;
    private final QueueClient poisonQueue;
    private final InboundProcessor processor;

    private final Map<String, InFlight> inFlight = new ConcurrentHashMap<>();
    private final List<Thread> pollers = new ArrayList<>();
    private @Nullable ScheduledExecutorService heartbeat;
    private volatile boolean running;

    public StorageQueueConnectorRunner(ConnectorsProperties.StorageQueue properties, QueueClient queue,
                                       QueueClient poisonQueue, InboundProcessor processor) {
        this.name = properties.requireName();
        this.properties = properties;
        this.queue = queue;
        this.poisonQueue = poisonQueue;
        this.processor = processor;
        if (properties.getMaxMessages() < 1 || properties.getMaxMessages() > 32) {
            throw new IllegalStateException("hooks-foundry.connectors.storage-queue[" + name + "].max-messages must be 1 to 32");
        }
    }

    // ---------- lifecycle ----------

    @Override
    public synchronized void start() {
        checkQueue();
        running = true;
        // Every third of the timeout: a slow or failed extension still leaves a second chance before it expires
        long period = Math.max(1000, properties.getVisibilityTimeout().toMillis() / 3);
        // A platform thread: its timing must not depend on the virtual thread scheduler being available
        ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("storage-queue-" + name + "-heartbeat").factory());
        heartbeat.scheduleWithFixedDelay(this::extendVisibility, period, period, TimeUnit.MILLISECONDS);
        this.heartbeat = heartbeat;
        for (int i = 0; i < properties.getConcurrency(); i++) {
            pollers.add(Thread.ofVirtual().name("storage-queue-" + name + "-" + i).start(this::poll));
        }
        log.info("Storage queue connector {} started on {} ({} pollers)", name, queue.getQueueUrl(),
                properties.getConcurrency());
    }

    @Override
    public void stop(Runnable callback) {
        running = false;
        Thread.ofVirtual().name("storage-queue-" + name + "-stop").start(() -> {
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
                poller.join(properties.getMaxPollInterval().plus(properties.getVisibilityTimeout()));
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
        log.info("Storage queue connector {} stopped", name);
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    // ---------- consumption ----------

    private void poll() {
        Duration idle = properties.getPollInterval();
        while (running) {
            List<QueueMessageItem> messages;
            try {
                messages = new ArrayList<>();
                queue.receiveMessages(properties.getMaxMessages(), properties.getVisibilityTimeout(), null, null)
                        .forEach(messages::add);
            } catch (RuntimeException e) {
                if (running) {
                    log.warn("Storage queue connector {}: receive failed, retrying in 5s: {}", name, e.getMessage());
                    sleep(Duration.ofSeconds(5));
                }
                continue;
            }
            if (messages.isEmpty()) {
                sleep(idle);
                idle = min(idle.multipliedBy(2), properties.getMaxPollInterval());
                continue;
            }
            idle = properties.getPollInterval();
            if (!running) {
                // Shutting down: hand them back right away rather than after the visibility timeout
                messages.forEach(m -> changeVisibility(m.getMessageId(), m.getPopReceipt(), Duration.ZERO));
                return;
            }
            try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                messages.forEach(message -> executor.submit(() -> process(message)));
            }
        }
    }

    private void process(QueueMessageItem message) {
        InFlight entry = new InFlight(message.getPopReceipt());
        inFlight.put(message.getMessageId(), entry);
        try {
            long receives = message.getDequeueCount();
            if (receives > properties.getMaxDequeueCount()) {
                entry.finish();
                poison(message, entry, "received " + receives + " times without being processed");
                return;
            }
            processor.processEvent(name, properties.getFormat(),
                    message.getBody().toString().getBytes(StandardCharsets.UTF_8), name + "/" + message.getMessageId());
            entry.finish();
            delete(message.getMessageId(), entry.popReceipt());
        } catch (UnprocessableInputException | JsonPathException e) {
            entry.finish();
            poison(message, entry, String.valueOf(e.getMessage()));
        } catch (RuntimeException e) {
            // Database down, ...: the message becomes visible again after its visibility timeout
            entry.finish();
            log.error("Storage queue connector {}: processing of message {} failed, it will be received again",
                    name, message.getMessageId(), e);
        } finally {
            inFlight.remove(message.getMessageId());
        }
    }

    /** Copies the message to the poison queue, then deletes it; left in the queue when the copy fails. */
    private void poison(QueueMessageItem message, InFlight entry, String reason) {
        log.error("Storage queue connector {}: message {} can never be processed ({}); moved to {}",
                name, message.getMessageId(), reason, poisonQueue.getQueueName());
        try {
            poisonQueue.sendMessage(message.getBody());
            delete(message.getMessageId(), entry.popReceipt());
        } catch (RuntimeException e) {
            log.error("Storage queue connector {}: could not move message {} to {}",
                    name, message.getMessageId(), poisonQueue.getQueueName(), e);
        }
    }

    private void extendVisibility() {
        inFlight.forEach((messageId, entry) -> entry.ifProcessing(() -> {
            try {
                String popReceipt = queue.updateMessage(messageId, entry.popReceipt(), null,
                        properties.getVisibilityTimeout()).getPopReceipt();
                entry.popReceipt(popReceipt);
            } catch (RuntimeException e) {
                // Never let it escape: a periodic task that throws is never run again
                log.warn("Storage queue connector {}: could not extend the visibility of {}: {}", name, messageId,
                        e.toString());
            }
        }));
    }

    private void changeVisibility(String messageId, String popReceipt, Duration visibility) {
        Duration rounded = Duration.ofSeconds(Math.min(MAX_VISIBILITY.toSeconds(), (visibility.toMillis() + 999) / 1000));
        try {
            queue.updateMessage(messageId, popReceipt, null, rounded);
        } catch (RuntimeException e) {
            // It becomes visible after its current visibility timeout instead
            log.warn("Storage queue connector {}: could not change visibility of {}: {}", name, messageId, e.getMessage());
        }
    }

    private void delete(String messageId, String popReceipt) {
        try {
            queue.deleteMessage(messageId, popReceipt);
        } catch (RuntimeException e) {
            // A failed delete only means a redelivery: its deliveries already exist and are not attempted again
            log.warn("Storage queue connector {}: delete of {} failed: {}", name, messageId, e.getMessage());
        }
    }

    /** Fails fast on a missing queue. */
    private void checkQueue() {
        try {
            queue.getProperties();
        } catch (QueueStorageException e) {
            if (QueueErrorCode.QUEUE_NOT_FOUND.equals(e.getErrorCode())) {
                throw new IllegalStateException("Storage queue connector " + name + ": queue "
                        + queue.getQueueUrl() + " does not exist", e);
            }
            log.warn("Storage queue connector {}: cannot read the properties of {}: {}", name, queue.getQueueUrl(),
                    e.getMessage());
        }
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * A message being processed. Its pop receipt changes each time its visibility is extended.
     * Finishing it and extending its visibility are mutually exclusive: the heartbeat must never
     * update a message being deleted, or invalidate the pop receipt of the delete.
     */
    private static final class InFlight {
        private String popReceipt;
        private boolean finished;

        InFlight(String popReceipt) {
            this.popReceipt = popReceipt;
        }

        synchronized String popReceipt() {
            return popReceipt;
        }

        synchronized void popReceipt(String value) {
            this.popReceipt = value;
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
