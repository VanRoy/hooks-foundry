package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Edit what a subscription receives and where. Signing keys and status have their own use cases.
 */
@Service
@RequiredArgsConstructor
public class UpdateSubscriptionUseCase {

    private final SubscriptionRepository repository;

    /** @return the updated subscription, empty when it does not exist */
    public Optional<Subscription> execute(UUID id, String name, String url, Set<String> eventTypes) {
        return repository.findById(id)
                .map(subscription -> repository.update(subscription.toBuilder()
                        .name(name)
                        .url(url)
                        .eventTypes(Set.copyOf(eventTypes))
                        .build()));
    }
}
