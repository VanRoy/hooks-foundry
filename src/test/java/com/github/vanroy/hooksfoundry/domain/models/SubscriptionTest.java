package com.github.vanroy.hooksfoundry.domain.models;

import com.github.vanroy.hooksfoundry.domain.exceptions.InvalidSigningKeyException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SubscriptionTest {

    // Standard Webhooks reference libraries test vector (cross-checked with openssl)
    private static final String V1_SECRET = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";
    private static final String V1_MSG_ID = "msg_p5jXN8AQM9LWM0D4loKWxJek";
    private static final long V1_TIMESTAMP = 1614265330L;
    private static final String V1_PAYLOAD = "{\"test\": 2432232314}";
    private static final String V1_EXPECTED = "v1,g0hM9SsE+OTPJTGt/tmIKtSyZlE3uFJELVlNIOLJ1OE=";

    // Asymmetric (v2a) example from the Standard Webhooks specification
    private static final String V2A_PRIVATE = "whsk_4uKPjji/dhB8w6GW3YYDnIMYvXcdHrvH6lidTr4Z+EY=";
    private static final String V2A_PUBLIC = "whpk_uWKK13PfwqyOgrqT0OrWKcS2uVD7e89+oUKnkoPjx7w=";
    private static final String V2A_ENDPOINT = "ep_2fVZdC8Kx9TR4ZoCqHWt3NnLgRb";
    private static final String V2A_MSG_ID = "msg_2KWPBgLlAfxdpx2AI54pPJ85f4W";
    private static final long V2A_TIMESTAMP = 1674087231L;
    private static final String V2A_PAYLOAD =
            "{\"type\":\"contact.created\",\"timestamp\":\"2022-11-03T20:26:10.344522Z\",\"data\":{\"id\":\"1f81eb52-5198-4599-803e-771906343485\"}}";
    private static final String V2A_EXPECTED =
            "v2a,kG9XaxZjAEpKB8KeQQb5G1Xp73YH5Rf5gxoWe7cg1kYMiyspdtZXe9w+dAwKeOurAwxfqmlOG/QR4m9s37DzAg==";

    @Test
    void symmetricSignatureMatchesReferenceVector() {
        var key = new Signature(V1_SECRET, null, null);

        assertThat(key.getType()).isEqualTo(SignatureType.SYMMETRIC);
        assertThat(key.sign("ignored-for-v1", V1_MSG_ID, V1_TIMESTAMP, V1_PAYLOAD)).isEqualTo(V1_EXPECTED);
    }

    @Test
    void asymmetricSignatureMatchesSpecificationExample() {
        var key = new Signature(V2A_PRIVATE, V2A_PUBLIC, null);

        assertThat(key.getType()).isEqualTo(SignatureType.ASYMMETRIC);
        assertThat(key.getVerificationKey()).isEqualTo(V2A_PUBLIC);
        assertThat(key.sign(V2A_ENDPOINT, V2A_MSG_ID, V2A_TIMESTAMP, V2A_PAYLOAD)).isEqualTo(V2A_EXPECTED);
    }

    @Test
    void generatedKeysUseStandardWebhooksPrefixes() {
        var symmetric = Signature.generate(SignatureType.SYMMETRIC);
        assertThat(symmetric.getSecret()).startsWith("whsec_");
        assertThat(symmetric.getPublicKey()).isNull();
        assertThat(SigningKeys.decodeSymmetricSecret(symmetric.getSecret())).hasSize(32);

        var asymmetric = Signature.generate(SignatureType.ASYMMETRIC);
        assertThat(asymmetric.getSecret()).startsWith("whsk_");
        assertThat(asymmetric.getVerificationKey()).startsWith("whpk_");
        String signature = asymmetric.sign("ep", "msg", 1L, "{}");
        assertThat(SigningKeys.verifyEd25519(asymmetric.getVerificationKey(), "ep.msg.1.{}",
                signature.substring("v2a,".length()))).isTrue();
    }

    @Test
    void rejectsKeysWithoutValidPrefixOrSize() {
        assertThatThrownBy(() -> Signature.ofSecret(UUID.randomUUID().toString()))
                .isInstanceOf(InvalidSigningKeyException.class).hasMessageContaining("whsec_");
        assertThatThrownBy(() -> Signature.ofSecret("whsec_dG9vLXNob3J0")) // "too-short": 9 bytes
                .isInstanceOf(InvalidSigningKeyException.class).hasMessageContaining("24 to 64 bytes");
        assertThatThrownBy(() -> Signature.ofSecret("whsec_not base64!"))
                .isInstanceOf(InvalidSigningKeyException.class).hasMessageContaining("base64");
        assertThatThrownBy(() -> new Signature(V2A_PRIVATE, "whsec_" + V2A_PUBLIC.substring(5), null))
                .isInstanceOf(InvalidSigningKeyException.class).hasMessageContaining("whpk_");
    }

    @Test
    void signsWithEveryActiveKeyAndSkipsExpiredOnes() {
        var symmetric = new Signature(V1_SECRET, null, Instant.now().plusSeconds(3600));
        var asymmetric = new Signature(V2A_PRIVATE, V2A_PUBLIC, null);
        var expired = new Signature(SigningKeys.generateSymmetricSecret(), null, Instant.now().minusSeconds(1));
        var subscription = subscriptionWith(asymmetric, symmetric, expired);

        String[] signatures = subscription.sign(UUID.randomUUID(), Instant.now(), "{}").split(" ");

        assertThat(signatures).hasSize(2);
        assertThat(signatures[0]).startsWith("v2a,");
        assertThat(signatures[1]).startsWith("v1,");
    }

    @Test
    void rotationKeepsKeyTypeAndPreviousKeyDuringGracePeriod() {
        var original = Signature.generate(SignatureType.ASYMMETRIC);
        var subscription = subscriptionWith(original);

        var rotated = subscription.rotateSignature();

        assertThat(rotated.getType()).isEqualTo(SignatureType.ASYMMETRIC);
        assertThat(subscription.getCurrentSignature()).isSameAs(rotated);
        assertThat(subscription.getSignatures()).containsExactly(rotated, original);
        assertThat(original.getExpiration()).isAfter(Instant.now());
        assertThat(subscription.sign(UUID.randomUUID(), Instant.now(), "{}").split(" ")).hasSize(2);
    }

    private static Subscription subscriptionWith(Signature... signatures) {
        return Subscription.builder()
                .id(UUID.randomUUID())
                .tenantId("tenant")
                .name("name")
                .url("https://example.com")
                .status(SubscriptionStatus.ENABLED)
                .eventTypes(Set.of("order.created"))
                .signatures(new ArrayDeque<>(List.of(signatures)))
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
    }
}
