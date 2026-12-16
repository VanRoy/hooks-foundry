package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.vanroy.hooksfoundry.domain.models.SignatureType;
import com.github.vanroy.hooksfoundry.domain.usecases.CreateSubscriptionUseCase;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.UUID;

/**
 * What the consumer needs to verify webhook signatures.
 *
 * @param secret     {@code whsec_} secret, symmetric subscriptions only
 * @param publicKey  {@code whpk_} public key, asymmetric subscriptions only
 * @param endpointId endpoint id included in the {@code v2a} signed content, asymmetric subscriptions only
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CreateSubscriptionResponseBody(
        UUID id,
        String signatureType,
        @Nullable String secret,
        @Nullable String publicKey,
        @Nullable String endpointId) {

    public static CreateSubscriptionResponseBody of(CreateSubscriptionUseCase.Response response) {
        boolean asymmetric = response.signatureType() == SignatureType.ASYMMETRIC;
        return new CreateSubscriptionResponseBody(
                response.id(),
                response.signatureType().name().toLowerCase(Locale.ROOT),
                asymmetric ? null : response.verificationKey(),
                asymmetric ? response.verificationKey() : null,
                response.endpointId());
    }
}
