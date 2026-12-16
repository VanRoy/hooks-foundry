package com.github.vanroy.hooksfoundry.domain.ports;

import com.github.vanroy.hooksfoundry.domain.models.Subscription;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

public interface SubscriptionRepository {

    Subscription create(Subscription subscription);

    Collection<Subscription> findEnabledByTenantAndEventType(String tenantId, String eventType);

    Optional<Subscription> findById(UUID id);
}
