package com.github.vanroy.hooksfoundry;

import org.assertj.db.type.DateTimeValue;
import org.assertj.db.type.TimeValue;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.jdbc.Sql;

@Sql("data/truncate_db.sql")
class SubscriptionRestApiIT extends AbstractIntegrationTest {

    private static final String UUID_REGEX = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String B64 = "[A-Za-z0-9+/]+={0,2}";

    @Test
    void shouldCreateSymmetricSubscriptionByDefault() {
        // given
        var body = """
                {
                 "url": "https://localhost:1234",
                 "name": "My first webhook",
                 "event_types": ["order.created", "order.publish"]
                 }""";

        // when
        restTestClient.post()
                .uri("/tenants/{tenantId}/subscriptions", "1")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange()
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.id").value(id -> org.assertj.core.api.Assertions.assertThat((String) id).matches(UUID_REGEX))
                .jsonPath("$.signature_type").isEqualTo("symmetric")
                .jsonPath("$.secret").value(s -> org.assertj.core.api.Assertions.assertThat((String) s).matches("whsec_" + B64))
                .jsonPath("$.public_key").doesNotExist()
                .jsonPath("$.endpoint_id").doesNotExist();

        // then
        assertThatTable("subscription").hasNumberOfRows(1)
                .row()
                .value("id").isUUID()
                .value("tenant_id").isEqualTo("1")
                .value("name").isEqualTo("My first webhook")
                .value("url").isEqualTo("https://localhost:1234")
                .value("status").isEqualTo("enabled")
                .value("event_types").is(pgArrayContainsExactly("order.created", "order.publish"))
                .value("signatures").is(pgObjectMatch("\\[\\{\"secret\": \"whsec_" + B64 + "\", \"expiration\": null, \"public_key\": null}]"))
                .value("created_at").isCloseTo(DateTimeValue.now(), TimeValue.of(0, 1))
                .value("updated_at").isCloseTo(DateTimeValue.now(), TimeValue.of(0, 1))
        ;
    }

    @Test
    void shouldCreateAsymmetricSubscriptionWithoutDisclosingPrivateKey() {
        var body = """
                {"url": "https://localhost:1234", "name": "ed25519", "event_types": ["order.created"],
                 "signature_type": "asymmetric"}""";

        restTestClient.post()
                .uri("/tenants/{tenantId}/subscriptions", "1")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange()
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.signature_type").isEqualTo("asymmetric")
                .jsonPath("$.public_key").value(k -> org.assertj.core.api.Assertions.assertThat((String) k).matches("whpk_" + B64))
                .jsonPath("$.endpoint_id").value(e -> org.assertj.core.api.Assertions.assertThat((String) e).matches(UUID_REGEX))
                .jsonPath("$.secret").doesNotExist();

        assertThatTable("subscription").hasNumberOfRows(1)
                .row()
                .value("signatures").is(pgObjectMatch(
                        "\\[\\{\"secret\": \"whsk_" + B64 + "\", \"expiration\": null, \"public_key\": \"whpk_" + B64 + "\"}]"));
    }

    @Test
    void shouldAcceptProvidedSymmetricSecret() {
        var secret = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";
        var body = """
                {"url": "https://localhost:1234", "name": "mine", "event_types": ["order.created"], "secret": "%s"}"""
                .formatted(secret);

        restTestClient.post()
                .uri("/tenants/{tenantId}/subscriptions", "1")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange()
                .expectStatus().isCreated()
                .expectBody()
                .jsonPath("$.secret").isEqualTo(secret);
    }

    @Test
    void shouldRejectInvalidSecrets() {
        for (String secret : new String[]{
                "2a806ede-aa41-4e19-93c6-3af8f3325c81", // no prefix
                "whsec_dG9vLXNob3J0",                   // 9 bytes, below the 24-byte minimum
        }) {
            restTestClient.post()
                    .uri("/tenants/{tenantId}/subscriptions", "1")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("""
                            {"url": "https://localhost:1234", "name": "bad", "secret": "%s"}""".formatted(secret))
                    .exchange()
                    .expectStatus().isBadRequest();
        }

        restTestClient.post()
                .uri("/tenants/{tenantId}/subscriptions", "1")
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"url": "https://localhost:1234", "name": "bad", "signature_type": "asymmetric",
                         "secret": "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw"}""")
                .exchange()
                .expectStatus().isBadRequest();

        assertThatTable("subscription").hasNumberOfRows(0);
    }
}
