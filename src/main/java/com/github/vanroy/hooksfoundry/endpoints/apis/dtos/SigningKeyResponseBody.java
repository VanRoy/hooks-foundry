package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.vanroy.hooksfoundry.domain.models.SignatureType;
import com.github.vanroy.hooksfoundry.domain.usecases.CreateSubscriptionUseCase;
import com.github.vanroy.hooksfoundry.domain.usecases.RotateSigningKeyUseCase;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.UUID;

/**
 * What the consumer needs to verify webhook signatures, returned once: on creation and on key rotation.
 *
 * @param secret     {@code whsec_} secret, symmetric subscriptions only
 * @param publicKey  {@code whpk_} public key, asymmetric subscriptions only
 * @param endpointId endpoint id included in the {@code v2a} signed content, asymmetric subscriptions only
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SigningKeyResponseBody(
        UUID id,
        String signatureType,
        @Nullable String secret,
        @Nullable String publicKey,
        @Nullable String endpointId) {

    public static SigningKeyResponseBody of(CreateSubscriptionUseCase.Response response) {
        return of(response.id(), response.signatureType(), response.verificationKey(), response.endpointId());
    }

    public static SigningKeyResponseBody of(RotateSigningKeyUseCase.Response response) {
        return of(response.id(), response.signatureType(), response.verificationKey(), response.endpointId());
    }

    private static SigningKeyResponseBody of(UUID id, SignatureType type, String verificationKey,
                                                     @Nullable String endpointId) {
        boolean asymmetric = type == SignatureType.ASYMMETRIC;
        return new SigningKeyResponseBody(
                id,
                type.name().toLowerCase(Locale.ROOT),
                asymmetric ? null : verificationKey,
                asymmetric ? verificationKey : null,
                endpointId);
    }
}
