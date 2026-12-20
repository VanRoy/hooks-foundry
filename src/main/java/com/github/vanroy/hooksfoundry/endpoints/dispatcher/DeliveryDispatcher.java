package com.github.vanroy.hooksfoundry.endpoints.dispatcher;

import com.github.vanroy.hooksfoundry.domain.models.DueDelivery;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import com.github.vanroy.hooksfoundry.domain.usecases.DeliverEventUseCase;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.SmartLifecycle;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Attempts the deliveries that are due: retries of failed deliveries, replays, and deliveries whose
 * first attempt never got recorded. Every instance runs one; they share the work through the delivery
 * log, each claiming due rows that the others skip ({@code FOR UPDATE SKIP LOCKED}).
 * <p>
 * A claimed delivery is reserved for the lease: if this instance stops or crashes before recording its
 * attempt, it becomes due again then, and another dispatcher attempts it.
 */
@Slf4j
public class DeliveryDispatcher implements SmartLifecycle {

    private static final Duration ERROR_BACKOFF = Duration.ofSeconds(5);

    private final WebhookEventLogRepository repository;
    private final DeliverEventUseCase deliverEventUseCase;
    private final Duration lease;
    private final Duration pollInterval;
    private final int batchSize;
    private final int concurrency;

    private final Semaphore slots;
    private @Nullable ExecutorService executor;
    private @Nullable Thread poller;
    private volatile boolean running;

    public DeliveryDispatcher(WebhookEventLogRepository repository, DeliverEventUseCase deliverEventUseCase,
                              Duration lease, Duration pollInterval, int batchSize, int concurrency) {
        this.repository = repository;
        this.deliverEventUseCase = deliverEventUseCase;
        this.lease = lease;
        this.pollInterval = pollInterval;
        this.batchSize = batchSize;
        this.concurrency = concurrency;
        this.slots = new Semaphore(concurrency);
    }

    @Override
    public synchronized void start() {
        running = true;
        executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("delivery-", 0).factory());
        poller = Thread.ofVirtual().name("delivery-dispatcher").start(this::poll);
        log.info("Delivery dispatcher started (lease {}, poll interval {}, concurrency {})",
                lease, pollInterval, concurrency);
    }

    @Override
    public synchronized void stop() {
        running = false;
        if (poller != null) {
            poller.interrupt();
            try {
                poller.join(Duration.ofSeconds(10));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            poller = null;
        }
        if (executor != null) {
            // Attempts in flight end within the HTTP timeouts; unfinished ones are due again after their lease
            executor.shutdown();
            try {
                if (!executor.awaitTermination(lease.toMillis(), TimeUnit.MILLISECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException e) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            }
            executor = null;
        }
        log.info("Delivery dispatcher stopped");
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        // Starts before the input connectors and stops after them
        return DEFAULT_PHASE - 1;
    }

    private void poll() {
        while (running) {
            try {
                // Never claim more than can be attempted right away: claimed rows would sit out their lease
                slots.acquire();
                int reserved = 1 + slots.drainPermits();
                int limit = Math.min(reserved, batchSize);
                slots.release(reserved - limit);
                int claimed = dispatch(limit);
                if (claimed < limit) {
                    Thread.sleep(pollInterval);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * Claims up to {@code limit} due deliveries and starts their attempts, each holding one of the
     * {@code limit} slots reserved by the caller; the unused slots are released.
     *
     * @return number of deliveries claimed
     */
    private int dispatch(int limit) throws InterruptedException {
        List<DueDelivery> due;
        try {
            due = repository.claimDue(limit, lease);
        } catch (RuntimeException e) {
            slots.release(limit);
            log.warn("Delivery dispatcher: polling failed, retrying in {}: {}", ERROR_BACKOFF, e.getMessage());
            Thread.sleep(ERROR_BACKOFF);
            return limit;
        }
        slots.release(limit - due.size());
        ExecutorService executor = this.executor;
        for (DueDelivery delivery : due) {
            if (executor == null) {
                slots.release();
                continue;
            }
            executor.execute(() -> {
                try {
                    deliverEventUseCase.attempt(delivery);
                } catch (RuntimeException e) {
                    log.error("Delivery {}: attempt could not be recorded, retried once its lease expires",
                            delivery.delivery().eventId(), e);
                } finally {
                    slots.release();
                }
            });
        }
        return due.size();
    }
}
