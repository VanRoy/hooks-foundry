package com.github.vanroy.hooksfoundry.endpoints.apis;

import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import com.github.vanroy.hooksfoundry.domain.usecases.ChangeSubscriptionStatusUseCase;
import com.github.vanroy.hooksfoundry.domain.usecases.CreateSubscriptionUseCase;
import com.github.vanroy.hooksfoundry.domain.usecases.DeleteSubscriptionUseCase;
import com.github.vanroy.hooksfoundry.domain.usecases.RotateSigningKeyUseCase;
import com.github.vanroy.hooksfoundry.domain.usecases.SendTestWebhookUseCase;
import com.github.vanroy.hooksfoundry.domain.usecases.UpdateSubscriptionUseCase;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.ChangeStatusRequestBody;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.CreateSubscriptionRequestBody;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.SigningKeyResponseBody;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.PageResponseBody;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.SubscriptionResponseBody;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.SubscriptionStatusValue;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.TestWebhookResponseBody;
import com.github.vanroy.hooksfoundry.endpoints.apis.dtos.UpdateSubscriptionRequestBody;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/**
 * Subscriptions of a tenant. Subscriptions of other tenants answer 404.
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/tenants/{tenantId}/subscriptions")
public class SubscriptionController {

    private final SubscriptionRepository repository;
    private final TenantSubscriptions tenantSubscriptions;
    private final CreateSubscriptionUseCase createUseCase;
    private final UpdateSubscriptionUseCase updateUseCase;
    private final ChangeSubscriptionStatusUseCase statusUseCase;
    private final RotateSigningKeyUseCase rotateUseCase;
    private final DeleteSubscriptionUseCase deleteUseCase;
    private final SendTestWebhookUseCase testUseCase;

    /** Newest first. */
    @GetMapping
    public PageResponseBody<SubscriptionResponseBody> list(
            @PathVariable String tenantId,
            @RequestParam(required = false) @Nullable SubscriptionStatusValue status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + TenantSubscriptions.DEFAULT_PAGE_SIZE) int size) {
        var search = new SubscriptionRepository.Search(tenantId, status == null ? null : status.toModel(), null);
        return PageResponseBody.of(
                repository.search(search, Math.max(0, page), TenantSubscriptions.pageSize(size)),
                SubscriptionResponseBody::of);
    }

    /** The response holds the signing secret (or public key): it is shown only once. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SigningKeyResponseBody create(@PathVariable String tenantId,
                                                 @Valid @RequestBody CreateSubscriptionRequestBody creationRequest) {
        return SigningKeyResponseBody.of(createUseCase.execute(creationRequest.toRequest(tenantId)));
    }

    @GetMapping("/{id}")
    public SubscriptionResponseBody get(@PathVariable String tenantId, @PathVariable UUID id) {
        return SubscriptionResponseBody.of(tenantSubscriptions.require(tenantId, id));
    }

    @PutMapping("/{id}")
    public SubscriptionResponseBody update(@PathVariable String tenantId, @PathVariable UUID id,
                                           @Valid @RequestBody UpdateSubscriptionRequestBody body) {
        tenantSubscriptions.require(tenantId, id);
        return SubscriptionResponseBody.of(
                updateUseCase.execute(id, body.name().strip(), body.url().strip(), body.eventTypeSet())
                        .orElseThrow(TenantSubscriptions::notFound));
    }

    /** Delivery history is kept; deliveries still in flight are dropped. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String tenantId, @PathVariable UUID id) {
        tenantSubscriptions.require(tenantId, id);
        if (!deleteUseCase.execute(id)) {
            throw TenantSubscriptions.notFound();
        }
    }

    @PutMapping("/{id}/status")
    public SubscriptionResponseBody changeStatus(@PathVariable String tenantId, @PathVariable UUID id,
                                                 @Valid @RequestBody ChangeStatusRequestBody body) {
        tenantSubscriptions.require(tenantId, id);
        return SubscriptionResponseBody.of(
                statusUseCase.execute(id, body.status().toModel()).orElseThrow(TenantSubscriptions::notFound));
    }

    /**
     * New signing key of the same type, returned once. The previous key keeps signing during a grace
     * period, so receivers can roll over without rejecting webhooks.
     */
    @PostMapping("/{id}/rotate-key")
    public SigningKeyResponseBody rotateKey(@PathVariable String tenantId, @PathVariable UUID id) {
        tenantSubscriptions.require(tenantId, id);
        return SigningKeyResponseBody.of(rotateUseCase.execute(id).orElseThrow(TenantSubscriptions::notFound));
    }

    /**
     * Sends a signed {@code hooks-foundry.test} webhook now, once, and reports the outcome.
     * 409 when the subscription is not enabled.
     */
    @PostMapping("/{id}/test")
    public TestWebhookResponseBody sendTest(@PathVariable String tenantId, @PathVariable UUID id) {
        Subscription subscription = tenantSubscriptions.require(tenantId, id);
        if (!subscription.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Subscription is " + SubscriptionStatusValue.of(subscription.getStatus()) + ": enable it first");
        }
        return TestWebhookResponseBody.of(testUseCase.execute(subscription));
    }
}
