package com.github.vanroy.hooksfoundry.domain.usecases;

import com.github.vanroy.hooksfoundry.domain.models.Signature;
import com.github.vanroy.hooksfoundry.domain.models.SignatureType;
import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.Optional;
import java.util.UUID;

/**
 * Generate a new signing key of the same type. The previous key keeps signing for a grace
 * period (see {@link Subscription#rotateSignature()}) so consumers can roll over.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RotateSigningKeyUseCase {

    private final SubscriptionRepository repository;

    /** @return the new key to hand over to the consumer, empty when the subscription does not exist */
    public Optional<Response> execute(UUID id) {
        return repository.findById(id).map(found -> {
            // Work on a copy: rotateSignature() mutates the key deque
            Subscription subscription = found.toBuilder().signatures(new ArrayDeque<>(found.getSignatures())).build();
            Signature key = subscription.rotateSignature();
            repository.update(subscription);
            log.info("Signing key rotated for subscription {}", id);
            return new Response(id, key.getType(), key.getVerificationKey(),
                    key.getType() == SignatureType.ASYMMETRIC ? subscription.getEndpointId() : null);
        });
    }

    /**
     * @param verificationKey {@code whsec_} secret (symmetric) or {@code whpk_} public key (asymmetric)
     */
    public record Response(UUID id, SignatureType signatureType, String verificationKey, @Nullable String endpointId) {
    }
}
