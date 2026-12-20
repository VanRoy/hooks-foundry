package com.github.vanroy.hooksfoundry.endpoints.apis;

import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/**
 * Scopes API calls to a tenant: a subscription of another tenant answers 404, like a missing one.
 */
@Component
@RequiredArgsConstructor
class TenantSubscriptions {

    static final int DEFAULT_PAGE_SIZE = 20;
    static final int MAX_PAGE_SIZE = 100;

    private final SubscriptionRepository repository;

    Subscription require(String tenantId, UUID id) {
        return repository.findById(id)
                .filter(subscription -> tenantId.equals(subscription.getTenantId()))
                .orElseThrow(TenantSubscriptions::notFound);
    }

    static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Subscription not found");
    }

    static int pageSize(int size) {
        return Math.clamp(size, 1, MAX_PAGE_SIZE);
    }
}
