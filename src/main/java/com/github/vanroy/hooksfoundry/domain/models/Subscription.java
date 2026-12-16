package com.github.vanroy.hooksfoundry.domain.models;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Value;

import java.time.Instant;
import java.util.*;

@Value
@AllArgsConstructor
@Builder(toBuilder = true)
public class Subscription {

    private static final int MAXIMUM_SIGNATURES = 2;
    private static final String SIGNATURE_DELIMITER = " ";

    UUID id;
    String tenantId;
    String url;
    Deque<Signature> signatures;
    String name;
    SubscriptionStatus status;
    Set<String> eventTypes;
    Instant createdAt;
    Instant updatedAt;

    public Subscription(String tenantId, String name, String url, Set<String> eventTypes, Signature signature) {
        this.id = UUID.randomUUID();
        this.tenantId = tenantId;
        this.name = name;
        this.url = url;
        this.signatures = new ArrayDeque<>(MAXIMUM_SIGNATURES);
        this.signatures.add(signature);
        this.status = SubscriptionStatus.ENABLED;
        this.eventTypes = eventTypes;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    /**
     * Standard Webhooks endpoint id, part of the asymmetric ({@code v2a}) signed content.
     * Stable for the subscription's lifetime and dot-free; shared with the consumer with the public key.
     */
    public String getEndpointId() {
        return this.id.toString();
    }

    /** The current (most recent) signing key. */
    public Signature getCurrentSignature() {
        Signature current = this.signatures.peekFirst();
        if (current == null) {
            throw new IllegalStateException("Subscription " + id + " has no signing key");
        }
        return current;
    }

    /**
     * Rotate the signing key: a new key of the same type becomes current, the previous one stays
     * valid for a grace period, and older ones are dropped.
     *
     * @return the new key
     */
    public Signature rotateSignature() {
        SignatureType type = getCurrentSignature().getType();
        while (signatures.size() >= MAXIMUM_SIGNATURES) {
            signatures.pollLast();
        }
        getCurrentSignature().expire();
        Signature newSignature = Signature.generate(type);
        this.signatures.addFirst(newSignature);
        return newSignature;
    }

    /**
     * Sign a webhook following the Standard Webhooks spec. One signature is produced per
     * non-expired key (space separated), so consumers keep verifying during a key rotation:
     * {@code v1,<base64>} for symmetric keys, {@code v2a,<base64>} for asymmetric ones.
     */
    public String sign(UUID eventId, Instant timestamp, String payload) {
        Instant now = Instant.now();
        StringJoiner signatures = new StringJoiner(SIGNATURE_DELIMITER);
        for (Signature signature : this.signatures) {
            if (signature.isActive(now)) {
                signatures.add(signature.sign(getEndpointId(), eventId.toString(), timestamp.getEpochSecond(), payload));
            }
        }
        return signatures.toString();
    }

    public boolean isEnabled() {
        return this.status == SubscriptionStatus.ENABLED;
    }
}
