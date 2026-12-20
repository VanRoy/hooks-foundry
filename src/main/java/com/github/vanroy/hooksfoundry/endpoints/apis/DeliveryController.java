package com.github.vanroy.hooksfoundry.endpoints.apis;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import com.github.vanroy.hooksfoundry.domain.usecases.ReplayWebhookUseCase;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.DeliveryResponseBody;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.PageResponseBody;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.ReplayResponseBody;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;
import java.util.UUID;

/**
 * Delivery log of a subscription: one entry per event sent to it, with the outcome of the last attempt.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/tenants/{tenantId}/subscriptions/{subscriptionId}/deliveries")
public class DeliveryController {

    private final TenantSubscriptions tenantSubscriptions;
    private final WebhookEventLogRepository eventLogRepository;
    private final ReplayWebhookUseCase replayWebhookUseCase;

    /**
     * Newest first.
     *
     * @param status only deliveries in one of these statuses (repeatable), any when absent
     */
    @GetMapping
    public PageResponseBody<DeliveryResponseBody> list(
            @PathVariable String tenantId,
            @PathVariable UUID subscriptionId,
            @RequestParam(required = false) @Nullable Set<EventLogStatus> status,
            @RequestParam(name = "event_type", required = false) @Nullable String eventType,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + TenantSubscriptions.DEFAULT_PAGE_SIZE) int size) {
        tenantSubscriptions.require(tenantId, subscriptionId);
        var search = new WebhookEventLogRepository.Search(null, subscriptionId,
                status == null ? Set.of() : status, eventType, null, null);
        return PageResponseBody.of(
                eventLogRepository.search(search, Math.max(0, page), TenantSubscriptions.pageSize(size)),
                DeliveryResponseBody::of);
    }

    /** A delivery with the body that was sent. */
    @GetMapping("/{deliveryId}")
    public DeliveryResponseBody get(@PathVariable String tenantId, @PathVariable UUID subscriptionId,
                           @PathVariable UUID deliveryId) {
        tenantSubscriptions.require(tenantId, subscriptionId);
        return DeliveryResponseBody.withPayload(find(subscriptionId, deliveryId));
    }

    /**
     * Re-queues a delivery that did not succeed, with a fresh retry budget. Returns 202 once queued:
     * the outcome shows up in the delivery log. 409 when it already succeeded or cannot be rebuilt.
     */
    @PostMapping("/{deliveryId}/replay")
    public ResponseEntity<ReplayResponseBody> replay(@PathVariable String tenantId,
                                                           @PathVariable UUID subscriptionId,
                                                           @PathVariable UUID deliveryId) {
        tenantSubscriptions.require(tenantId, subscriptionId);
        var result = replayWebhookUseCase.replayWebhook(subscriptionId, deliveryId);
        HttpStatus status = switch (result.status()) {
            case "QUEUED" -> HttpStatus.ACCEPTED;
            case "NOT_FOUND" -> HttpStatus.NOT_FOUND;
            default -> HttpStatus.CONFLICT;
        };
        return ResponseEntity.status(status).body(new ReplayResponseBody(
                result.webhookId(), result.replayed(), result.attemptCount(), result.status()));
    }

    private EventLog find(UUID subscriptionId, UUID deliveryId) {
        return eventLogRepository.findById(deliveryId)
                .filter(log -> log.getSubscriptionId().equals(subscriptionId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Delivery not found"));
    }
}
