package com.github.vanroy.hooksfoundry.it.api;

import com.github.vanroy.hooksfoundry.it.support.AbstractIntegrationTest;
import com.jayway.jsonpath.JsonPath;
import org.assertj.db.type.DateTimeValue;
import org.assertj.db.type.TimeValue;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.jdbc.Sql;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

@Sql("/sql/truncate_db.sql")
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

    @Test
    void shouldReadListUpdateAndDeleteSubscriptionsOfATenantOnly() {
        String id = create("acme", "https://hooks.example.com/a", "first");
        create("acme", "https://hooks.example.com/b", "second");
        String other = create("globex", "https://hooks.example.com/c", "other tenant");

        restTestClient.get().uri("/tenants/acme/subscriptions").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.items.length()").isEqualTo(2)
                .jsonPath("$.items[0].name").isEqualTo("second") // newest first
                .jsonPath("$.has_more").isEqualTo(false);
        restTestClient.get().uri("/tenants/acme/subscriptions?size=1").exchange()
                .expectBody()
                .jsonPath("$.items.length()").isEqualTo(1)
                .jsonPath("$.has_more").isEqualTo(true);

        restTestClient.get().uri("/tenants/acme/subscriptions/{id}", id).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.tenant_id").isEqualTo("acme")
                .jsonPath("$.url").isEqualTo("https://hooks.example.com/a")
                .jsonPath("$.status").isEqualTo("enabled")
                .jsonPath("$.event_types[0]").isEqualTo("order.created")
                .jsonPath("$.signature_type").isEqualTo("symmetric")
                .jsonPath("$.secret").doesNotExist();

        // Another tenant's subscription is invisible, whatever the operation
        restTestClient.get().uri("/tenants/acme/subscriptions/{id}", other).exchange().expectStatus().isNotFound();
        restTestClient.delete().uri("/tenants/acme/subscriptions/{id}", other).exchange().expectStatus().isNotFound();
        restTestClient.post().uri("/tenants/acme/subscriptions/{id}/rotate-key", other).exchange().expectStatus().isNotFound();
        restTestClient.get().uri("/tenants/acme/subscriptions/{id}/deliveries", other).exchange().expectStatus().isNotFound();

        restTestClient.put().uri("/tenants/acme/subscriptions/{id}", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"url": "https://hooks.example.com/new", "name": "renamed", "event_types": ["order.shipped", "order.created"]}""")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.name").isEqualTo("renamed")
                .jsonPath("$.url").isEqualTo("https://hooks.example.com/new")
                .jsonPath("$.event_types[0]").isEqualTo("order.created")
                .jsonPath("$.event_types[1]").isEqualTo("order.shipped");

        restTestClient.put().uri("/tenants/acme/subscriptions/{id}/status", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"status\": \"paused\"}")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("paused");
        restTestClient.get().uri("/tenants/acme/subscriptions?status=paused").exchange()
                .expectBody().jsonPath("$.items.length()").isEqualTo(1);

        restTestClient.delete().uri("/tenants/acme/subscriptions/{id}", id).exchange().expectStatus().isNoContent();
        restTestClient.get().uri("/tenants/acme/subscriptions/{id}", id).exchange().expectStatus().isNotFound();
        assertThatTable("subscription").hasNumberOfRows(2);
    }

    @Test
    void shouldRejectInvalidUpdates() {
        String id = create("acme", "https://hooks.example.com/a", "first");
        for (String body : new String[]{
                "{\"url\": \"ftp://hooks.example.com\", \"name\": \"x\"}",
                "{\"url\": \"https://hooks.example.com\", \"name\": \"\"}",
                "{\"name\": \"no url\"}",
        }) {
            restTestClient.put().uri("/tenants/acme/subscriptions/{id}", id)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange()
                    .expectStatus().isBadRequest();
        }
        restTestClient.put().uri("/tenants/acme/subscriptions/{id}/status", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"status\": \"sleeping\"}")
                .exchange()
                .expectStatus().isBadRequest();
    }

    @Test
    void shouldRotateTheSigningKey() {
        String id = create("acme", "https://hooks.example.com/a", "first");

        restTestClient.post().uri("/tenants/acme/subscriptions/{id}/rotate-key", id).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.id").isEqualTo(id)
                .jsonPath("$.secret").value(s -> assertThat((String) s).matches("whsec_" + B64));

        // The previous key stays for the grace period
        assertThatTable("subscription").row()
                .value("signatures").is(pgObjectMatch("\\[\\{\"secret\": \"whsec_" + B64 + "\", \"expiration\": null, \"public_key\": null}, "
                        + "\\{\"secret\": \"whsec_" + B64 + "\", \"expiration\": \"[^\"]+\", \"public_key\": null}]"));
    }

    @Test
    void shouldSendATestWebhookAndLogIt() {
        wireMock.register(post("/test-hook").willReturn(aResponse().withStatus(204)));
        String id = create("acme", "http://localhost:8888/test-hook", "test me");

        restTestClient.post().uri("/tenants/acme/subscriptions/{id}/test", id).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.delivered").isEqualTo(true)
                .jsonPath("$.webhook_id").value(w -> assertThat((String) w).matches(UUID_REGEX));

        wireMock.verifyThat(1, postRequestedFor(urlEqualTo("/test-hook"))
                .withHeader("X-HookFoundry-Event", equalTo("hooks-foundry.test"))
                .withHeader("webhook-signature", matching("v1," + B64)));

        restTestClient.get().uri("/tenants/acme/subscriptions/{id}/deliveries", id).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.items.length()").isEqualTo(1)
                .jsonPath("$.items[0].status").isEqualTo("SUCCESS")
                .jsonPath("$.items[0].event_type").isEqualTo("hooks-foundry.test")
                .jsonPath("$.items[0].payload").doesNotExist();
        String deliveryId = firstDeliveryId(id);

        restTestClient.get().uri("/tenants/acme/subscriptions/{id}/deliveries/{d}", id, deliveryId).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.payload").value(p -> assertThat((String) p).contains("\"type\":\"hooks-foundry.test\""));
        restTestClient.get().uri("/tenants/acme/subscriptions/{id}/deliveries?status=FAILED", id).exchange()
                .expectBody().jsonPath("$.items.length()").isEqualTo(0);
        // Successful deliveries are not replayed
        restTestClient.post().uri("/tenants/acme/subscriptions/{id}/deliveries/{d}/replay", id, deliveryId).exchange()
                .expectStatus().isEqualTo(409);
    }

    @Test
    void shouldNotFindDeliveriesOfAnotherSubscription() {
        wireMock.register(post("/hook").willReturn(aResponse().withStatus(200)));
        String id = create("acme", "http://localhost:8888/hook", "first");
        String other = create("acme", "http://localhost:8888/hook", "second");
        restTestClient.post().uri("/tenants/acme/subscriptions/{id}/test", id).exchange().expectStatus().isOk();
        String deliveryId = firstDeliveryId(id);

        // Same tenant, but the delivery belongs to the first subscription
        restTestClient.get().uri("/tenants/acme/subscriptions/{id}/deliveries/{d}", other, deliveryId).exchange()
                .expectStatus().isNotFound();
        restTestClient.post().uri("/tenants/acme/subscriptions/{id}/deliveries/{d}/replay", other, deliveryId).exchange()
                .expectStatus().isNotFound()
                .expectBody().jsonPath("$.status").isEqualTo("NOT_FOUND");
        restTestClient.post().uri("/tenants/acme/subscriptions/{id}/deliveries/{d}/replay", id, UUID.randomUUID()).exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void shouldReportAFailedTestWebhookWithoutRetryingIt() {
        wireMock.register(post("/down").willReturn(aResponse().withStatus(503)));
        String id = create("acme", "http://localhost:8888/down", "down");

        restTestClient.post().uri("/tenants/acme/subscriptions/{id}/test", id).exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.delivered").isEqualTo(false)
                .jsonPath("$.http_status").isEqualTo(503)
                .jsonPath("$.error").value(e -> assertThat((String) e).contains("503"));
        restTestClient.get().uri("/tenants/acme/subscriptions/{id}/deliveries", id).exchange()
                .expectBody().jsonPath("$.items[0].status").isEqualTo("FAILED");

        restTestClient.put().uri("/tenants/acme/subscriptions/{id}/status", id)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"status\": \"disabled\"}")
                .exchange().expectStatus().isOk();
        restTestClient.post().uri("/tenants/acme/subscriptions/{id}/test", id).exchange()
                .expectStatus().isEqualTo(409);
    }

    private String create(String tenant, String url, String name) {
        Map<?, ?> created = restTestClient.post()
                .uri("/tenants/{tenantId}/subscriptions", tenant)
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"url": "%s", "name": "%s", "event_types": ["order.created"]}""".formatted(url, name))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(Map.class)
                .returnResult().getResponseBody();
        return String.valueOf(Objects.requireNonNull(created).get("id"));
    }

    private String firstDeliveryId(String subscriptionId) {
        String page = restTestClient.get().uri("/tenants/acme/subscriptions/{id}/deliveries", subscriptionId)
                .exchange()
                .expectBody(String.class)
                .returnResult().getResponseBody();
        return JsonPath.read(Objects.requireNonNull(page), "$.items[0].id");
    }
}
