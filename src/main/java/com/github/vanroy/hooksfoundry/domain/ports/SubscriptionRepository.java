package com.github.vanroy.hooksfoundry.domain.ports;

import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.models.SubscriptionStatus;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface SubscriptionRepository {

    Subscription create(Subscription subscription);

    Collection<Subscription> findEnabledByTenantAndEventType(String tenantId, String eventType);

    Optional<Subscription> findById(UUID id);

    Map<UUID, Subscription> findAllById(Collection<UUID> ids);

    /** Newest first. */
    Slice<Subscription> search(Search search, int page, int size);

    /** Persist name, url, status, event types and signing keys; {@code updated_at} is refreshed. */
    Subscription update(Subscription subscription);

    /** @return {@code false} when the subscription did not exist */
    boolean delete(UUID id);

    List<String> findTenants();

    Map<SubscriptionStatus, Long> countByStatus();

    /**
     * @param tenantId exact tenant, any when {@code null}
     * @param status   any when {@code null}
     * @param text     case-insensitive match on name or url, any when {@code null}
     */
    record Search(@Nullable String tenantId, @Nullable SubscriptionStatus status, @Nullable String text) {
    }
}
