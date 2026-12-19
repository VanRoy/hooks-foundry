package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.models.SubscriptionStatus;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

/**
 * Enable, pause or disable a subscription. Deliveries reaching a non-enabled subscription
 * are discarded (see {@link DeliverEventUseCase}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChangeSubscriptionStatusUseCase {

    private final SubscriptionRepository repository;

    /** @return the updated subscription, empty when it does not exist */
    public Optional<Subscription> execute(UUID id, SubscriptionStatus status) {
        return repository.findById(id).map(subscription -> {
            if (subscription.getStatus() == status) {
                return subscription;
            }
            log.info("Subscription {} status {} -> {}", id, subscription.getStatus(), status);
            return repository.update(subscription.toBuilder().status(status).build());
        });
    }
}
