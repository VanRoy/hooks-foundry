package com.github.vanroy.hooksfoundry.domain.models;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * One signing key of a subscription, serialized the Standard Webhooks way:
 * <ul>
 *   <li>symmetric: {@code secret = whsec_...}, no public key;</li>
 *   <li>asymmetric: {@code secret = whsk_...} (never shown to consumers), {@code publicKey = whpk_...}.</li>
 * </ul>
 */
@Getter
@EqualsAndHashCode
public class Signature {

    private static final Duration EXPIRATION_TIME = Duration.ofDays(1);

    private final String secret;
    private final @Nullable String publicKey;
    private @Nullable Instant expiration;

    @JsonCreator
    public Signature(@JsonProperty("secret") String secret,
                     @JsonProperty("public_key") @Nullable String publicKey,
                     @JsonProperty("expiration") @Nullable Instant expiration) {
        this.secret = secret;
        this.publicKey = publicKey;
        this.expiration = expiration;
        validate();
    }

    public static Signature generate(SignatureType type) {
        return switch (type) {
            case SYMMETRIC -> new Signature(SigningKeys.generateSymmetricSecret(), null, null);
            case ASYMMETRIC -> {
                String[] pair = SigningKeys.generateKeyPair();
                yield new Signature(pair[0], pair[1], null);
            }
        };
    }

    /** A symmetric key from a consumer-provided {@code whsec_} secret. */
    public static Signature ofSecret(String secret) {
        return new Signature(secret, null, null);
    }

    @JsonIgnore
    public SignatureType getType() {
        return secret.startsWith(SigningKeys.PRIVATE_KEY_PREFIX) ? SignatureType.ASYMMETRIC : SignatureType.SYMMETRIC;
    }

    /**
     * What the consumer needs to verify: the {@code whsec_} secret, or the {@code whpk_} public key
     * (the private key is never disclosed).
     */
    @JsonIgnore
    public String getVerificationKey() {
        return getType() == SignatureType.ASYMMETRIC ? requirePublicKey() : secret;
    }

    @JsonIgnore
    public boolean isActive(Instant now) {
        return expiration == null || expiration.isAfter(now);
    }

    public void expire() {
        this.expiration = Instant.now().plus(EXPIRATION_TIME).truncatedTo(ChronoUnit.SECONDS);
    }

    /**
     * @return {@code v1,<base64>} (symmetric, over {@code msgId.timestamp.payload}) or
     * {@code v2a,<base64>} (asymmetric, over {@code endpointId.msgId.timestamp.payload})
     */
    String sign(String endpointId, String msgId, long timestamp, String payload) {
        String content = msgId + "." + timestamp + "." + payload;
        return switch (getType()) {
            case SYMMETRIC -> "v1," + SigningKeys.hmac(secret, content);
            case ASYMMETRIC -> "v2a," + SigningKeys.ed25519(secret, endpointId + "." + content);
        };
    }

    private void validate() {
        if (getType() == SignatureType.ASYMMETRIC) {
            SigningKeys.decodePrivateKey(secret);
            SigningKeys.decodePublicKey(requirePublicKey());
        } else {
            SigningKeys.decodeSymmetricSecret(secret);
        }
    }

    private String requirePublicKey() {
        if (publicKey == null) {
            throw new IllegalStateException("Asymmetric signing key without its " + SigningKeys.PUBLIC_KEY_PREFIX + " public key");
        }
        return publicKey;
    }
}
