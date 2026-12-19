package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Remove a subscription. Its delivery history is kept; deliveries still queued for it
 * are dropped when they are consumed (see {@link DeliverEventUseCase}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeleteSubscriptionUseCase {

    private final SubscriptionRepository repository;

    /** @return {@code false} when the subscription did not exist */
    public boolean execute(UUID id) {
        boolean deleted = repository.delete(id);
        if (deleted) {
            log.info("Subscription {} deleted", id);
        }
        return deleted;
    }
}
