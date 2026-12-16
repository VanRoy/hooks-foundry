package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import com.github.vanroy.hooksfoundry.domain.models.SignatureType;
import com.github.vanroy.hooksfoundry.domain.usecases.CreateSubscriptionUseCase;
import jakarta.validation.constraints.Pattern;
import org.hibernate.validator.constraints.URL;
import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * @param signatureType {@code symmetric} (default, HMAC {@code v1}) or {@code asymmetric} (Ed25519 {@code v2a})
 * @param secret        optional {@code whsec_} secret to use instead of a generated one (symmetric only)
 */
public record CreateSubscriptionRequestBody(
        @URL String url,
        String name,
        @Nullable Set<String> eventTypes,
        @Nullable SignatureTypeValue signatureType,
        @Pattern(regexp = "^whsec_[A-Za-z0-9+/]+={0,2}$", message = "must be a Standard Webhooks secret (whsec_<base64>)")
        @Nullable String secret
) {
    public CreateSubscriptionUseCase.Request toRequest(String tenantId) {
        return CreateSubscriptionUseCase.Request.builder()
                .tenantId(tenantId)
                .url(this.url)
                .name(this.name)
                .eventTypes(this.eventTypes)
                .signatureType(this.signatureType == null ? null : this.signatureType.type)
                .secret(this.secret)
                .build();
    }

    public enum SignatureTypeValue {
        symmetric(SignatureType.SYMMETRIC),
        asymmetric(SignatureType.ASYMMETRIC);

        private final SignatureType type;

        SignatureTypeValue(SignatureType type) {
            this.type = type;
        }
    }
}
