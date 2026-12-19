package com.github.vanroy.hooksfoundry;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Sql("data/truncate_db.sql")
class AdminConsoleIT extends AbstractIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanEventLogs() {
        jdbcTemplate.update("truncate table webhook_event_logs");
    }

    @Test
    void shouldRedirectRootToSubscriptions() {
        // The test client follows redirects
        assertThat(getHtml("/")).contains("<title>Subscriptions · Hooks Foundry</title>");
    }

    @Test
    @Sql({"data/truncate_db.sql", "data/one_subscription.sql"})
    void shouldListSubscriptions() {
        String html = getHtml("/ui/subscriptions");

        assertThat(html).contains("tenant-01", "http://localhost:8888/test", "Enabled");
    }

    @Test
    void shouldCreateSubscriptionAndRevealSecretOnce() {
        String html = restTestClient.post().uri("/ui/subscriptions")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("tenantId=acme&name=orders-sync&url=https%3A%2F%2Fexample.com%2Fhook&eventTypes=order.created%2C+order.paid&signatureType=symmetric&secret=")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value("HX-Push-Url", url -> assertThat(url).startsWith("/ui/subscriptions/"))
                .returnResult(String.class).getResponseBody();

        assertThat(html).contains("Subscription created", "orders-sync", "hx-history=\"false\"").containsPattern("whsec_[A-Za-z0-9+/]+");
        assertThatTable("subscription").hasNumberOfRows(1)
                .row()
                .value("tenant_id").isEqualTo("acme")
                .value("name").isEqualTo("orders-sync")
                .value("event_types").is(pgArrayContainsExactly("order.created", "order.paid"));

        // The secret is not shown again
        assertThat(getHtml("/ui/subscriptions/" + subscriptionId())).doesNotContainPattern("whsec_[A-Za-z0-9+/]{8,}");
    }

    @Test
    void shouldRejectInvalidForm() {
        String html = restTestClient.post().uri("/ui/subscriptions")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("tenantId=&name=x&url=htps%3A%2F%2Fexample.com&signatureType=symmetric&secret=nope")
                .exchange()
                .expectStatus().isOk()
                .returnResult(String.class).getResponseBody();

        assertThat(html).contains("Tenant is required", "URL must be a valid http(s) URL", "Secret must be a Standard Webhooks secret");
        assertThatTable("subscription").hasNumberOfRows(0);
    }

    @Test
    @Sql({"data/truncate_db.sql", "data/one_subscription.sql"})
    void shouldPauseSubscription() {
        UUID id = subscriptionId();

        String html = postForm("/ui/subscriptions/" + id + "/status", "status=PAUSED");

        assertThat(html).contains("Subscription paused");
        assertThatTable("subscription").row().value("status").isEqualTo("paused");
    }

    @Test
    void shouldRotateSigningKey() {
        restTestClient.post().uri("/tenants/acme/subscriptions")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"url\": \"https://example.com/hook\", \"name\": \"rotate-me\", \"event_types\": [\"order.created\"]}")
                .exchange()
                .expectStatus().isCreated();
        UUID id = subscriptionId();

        String html = postForm("/ui/subscriptions/" + id + "/rotate-key", "");

        assertThat(html).contains("New signing key").containsPattern("whsec_[A-Za-z0-9+/]+");
        // New key first (no expiration), previous key kept for the grace period
        assertThatTable("subscription").row().value("signatures").is(pgObjectMatch(
                "\\[\\{\"secret\": \"whsec_[^\"]+\", \"expiration\": null, \"public_key\": null}, "
                        + "\\{\"secret\": \"whsec_[^\"]+\", \"expiration\": (?!null)[^,]+, \"public_key\": null}]"));
    }

    @Test
    @Sql({"data/truncate_db.sql", "data/one_subscription.sql"})
    void shouldDeleteSubscription() {
        UUID id = subscriptionId();

        // Redirected (and followed) to the list, with a notice
        String html = postForm("/ui/subscriptions/" + id + "/delete", "");

        assertThat(html).contains("deleted", "No subscriptions yet");

        assertThatTable("subscription").hasNumberOfRows(0);
    }

    @Test
    @Sql({"data/truncate_db.sql", "data/one_subscription.sql"})
    void shouldFilterDeliveriesByStatus() {
        UUID subscriptionId = subscriptionId();
        UUID delivered = insertLog(subscriptionId, "SUCCESS", 200);
        UUID deadLetter = insertLog(subscriptionId, "DEAD_LETTER", 500);

        String html = getHtml("/ui/deliveries?status=DEAD_LETTER");

        assertThat(html).contains("/ui/deliveries/" + deadLetter).doesNotContain("/ui/deliveries/" + delivered);
        assertThat(getHtml("/ui/deliveries/" + deadLetter)).contains("Replay delivery", "Gave up after");
    }

    private String getHtml(String uri) {
        String html = restTestClient.get().uri(uri)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentTypeCompatibleWith(MediaType.TEXT_HTML)
                .returnResult(String.class).getResponseBody();
        return Objects.requireNonNull(html);
    }

    private String postForm(String uri, String body) {
        String html = restTestClient.post().uri(uri)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(body)
                .exchange()
                .expectStatus().isOk()
                .returnResult(String.class).getResponseBody();
        return Objects.requireNonNull(html);
    }

    private UUID subscriptionId() {
        return Objects.requireNonNull(jdbcTemplate.queryForObject("select id from subscription limit 1", UUID.class));
    }

    private UUID insertLog(UUID subscriptionId, String status, int httpStatus) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                        insert into webhook_event_logs (id, subscription_id, event_id, event_type, destination, status,
                            attempt_count, last_http_status, payload, signature)
                        values (?, ?, ?, 'order.created', 'http://localhost:8888/test', ?, 1, ?, '{"id": 1}', 'v1,abc')""",
                id, subscriptionId, UUID.randomUUID(), status, httpStatus);
        return id;
    }
}
