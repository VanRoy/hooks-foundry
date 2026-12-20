package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.vanroy.hooksfoundry.domain.models.Signature;
import com.github.vanroy.hooksfoundry.domain.models.SignatureType;
import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * A subscription. Secrets are never returned here: they are shown once, on creation and key rotation.
 *
 * @param publicKey  current {@code whpk_} public key, asymmetric subscriptions only
 * @param endpointId endpoint id included in the {@code v2a} signed content, asymmetric subscriptions only
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SubscriptionResponseBody(
        UUID id,
        String tenantId,
        String name,
        String url,
        SubscriptionStatusValue status,
        List<String> eventTypes,
        String signatureType,
        @Nullable String publicKey,
        @Nullable String endpointId,
        Instant createdAt,
        Instant updatedAt) {

    public static SubscriptionResponseBody of(Subscription subscription) {
        Signature key = subscription.getCurrentSignature();
        boolean asymmetric = key.getType() == SignatureType.ASYMMETRIC;
        return new SubscriptionResponseBody(
                subscription.getId(),
                subscription.getTenantId(),
                subscription.getName(),
                subscription.getUrl(),
                SubscriptionStatusValue.of(subscription.getStatus()),
                subscription.getEventTypes().stream().sorted().toList(),
                key.getType().name().toLowerCase(Locale.ROOT),
                asymmetric ? key.getVerificationKey() : null,
                asymmetric ? subscription.getEndpointId() : null,
                subscription.getCreatedAt(),
                subscription.getUpdatedAt());
    }
}
