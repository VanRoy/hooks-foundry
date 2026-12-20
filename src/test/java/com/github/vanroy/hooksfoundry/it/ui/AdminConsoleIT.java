package com.github.vanroy.hooksfoundry.it.ui;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.vanroy.hooksfoundry.it.support.AbstractIntegrationTest;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.jdbc.Sql;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Sql("/sql/truncate_db.sql")
class AdminConsoleIT extends AbstractIntegrationTest {

    @BeforeEach
    void cleanEventLogs() {
        jdbcTemplate.update("truncate table event, delivery");
    }

    @Test
    void shouldRedirectRootToSubscriptions() {
        // The test client follows redirects
        assertThat(getHtml("/")).contains("<title>Subscriptions · Hooks Foundry</title>");
    }

    @Test
    @Sql({"/sql/truncate_db.sql", "/sql/one_subscription.sql"})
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

        assertThat(html).contains("Subscription created", "orders-sync", "<dialog data-open").containsPattern("whsec_[A-Za-z0-9+/]+");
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
    @Sql({"/sql/truncate_db.sql", "/sql/one_subscription.sql"})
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
    @Sql({"/sql/truncate_db.sql", "/sql/one_subscription.sql"})
    void shouldDeleteSubscription() {
        UUID id = subscriptionId();

        // Redirected (and followed) to the list, with a notice
        String html = postForm("/ui/subscriptions/" + id + "/delete", "");

        assertThat(html).contains("deleted", "No subscriptions yet");

        assertThatTable("subscription").hasNumberOfRows(0);
    }

    @Test
    @Sql({"/sql/truncate_db.sql", "/sql/one_subscription.sql"})
    void shouldFilterDeliveriesByStatus() {
        UUID subscriptionId = subscriptionId();
        UUID delivered = insertLog(subscriptionId, "SUCCESS", 200);
        UUID deadLetter = insertLog(subscriptionId, "DEAD_LETTER", 500);

        String html = getHtml("/ui/deliveries?status=DEAD_LETTER");

        assertThat(html).contains("/ui/deliveries/" + deadLetter).doesNotContain("/ui/deliveries/" + delivered);
        assertThat(getHtml("/ui/deliveries/" + deadLetter)).contains("Replay delivery", "Gave up after");
    }

    @Test
    @Sql({"/sql/truncate_db.sql", "/sql/one_subscription.sql"})
    void shouldSearchDeliveries() {
        UUID subscriptionId = subscriptionId();
        UUID delivery = insertLog(subscriptionId, "SUCCESS", 200);

        assertThat(getHtml("/ui/deliveries?tenant=tenant-01")).as("by tenant").contains("/ui/deliveries/" + delivery);
        assertThat(getHtml("/ui/deliveries?event_type=order.created")).as("by event type").contains("/ui/deliveries/" + delivery);
        assertThat(getHtml("/ui/deliveries?q=localhost")).as("by destination").contains("/ui/deliveries/" + delivery);
        assertThat(getHtml("/ui/deliveries?range=1h")).as("by time range").contains("/ui/deliveries/" + delivery);
        assertThat(getHtml("/ui/deliveries?q=" + delivery)).as("by id").contains("/ui/deliveries/" + delivery);
        assertThat(getHtml("/ui/deliveries?subscription=" + subscriptionId)).as("by subscription").contains("/ui/deliveries/" + delivery);
        // No match
        assertThat(getHtml("/ui/deliveries?tenant=other-tenant")).doesNotContain("/ui/deliveries/" + delivery);
        assertThat(getHtml("/ui/deliveries?event_type=order.paid")).doesNotContain("/ui/deliveries/" + delivery);
        assertThat(getHtml("/ui/deliveries?q=example.org")).doesNotContain("/ui/deliveries/" + delivery);
    }

    @Test
    void shouldShowNewSubscriptionForm() {
        String html = getHtml("/ui/subscriptions/new");

        assertThat(html).contains("<title>New subscription · Hooks Foundry</title>", "Create subscription");
    }

    @Test
    @Sql({"/sql/truncate_db.sql", "/sql/one_subscription.sql"})
    void shouldEditSubscription() {
        UUID id = subscriptionId();
        assertThat(getHtml("/ui/subscriptions/" + id + "/edit"))
                .contains("Edit subscription", "Save changes", "http://localhost:8888/test", "order.created, order.shipped");

        String html = postForm("/ui/subscriptions/" + id,
                "tenantId=tenant-01&name=renamed&url=https%3A%2F%2Fexample.com%2Fnew&eventTypes=order.paid");

        assertThat(html).contains("Subscription updated", "renamed");
        assertThatTable("subscription").row()
                .value("name").isEqualTo("renamed")
                .value("url").isEqualTo("https://example.com/new")
                .value("event_types").is(pgArrayContainsExactly("order.paid"));
    }

    @Test
    @Sql({"/sql/truncate_db.sql", "/sql/one_subscription.sql"})
    void shouldRejectInvalidUpdate() {
        UUID id = subscriptionId();

        String html = postForm("/ui/subscriptions/" + id,
                "tenantId=tenant-01&name=&url=htps%3A%2F%2Fexample.com&eventTypes=order.paid");

        assertThat(html).contains("Edit subscription", "Name is required", "URL must be a valid http(s) URL");
        assertThatTable("subscription").row()
                .value("url").isEqualTo("http://localhost:8888/test")
                .value("event_types").is(pgArrayContainsExactly("order.created", "order.shipped"));
    }

    @Test
    @Sql({"/sql/truncate_db.sql", "/sql/one_subscription.sql"})
    void shouldNotReplayASuccessfulDelivery() {
        UUID delivered = insertLog(subscriptionId(), "SUCCESS", 200);

        String html = restTestClient.post().uri("/ui/deliveries/" + delivered + "/replay")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("HX-Push-Url", "/ui/deliveries/" + delivered)
                .returnResult(String.class).getResponseBody();

        assertThat(html).contains("Delivery already succeeded");
    }

    @Test
    @Sql({"/sql/truncate_db.sql", "/sql/one_subscription.sql"})
    void shouldReplayADeadLetteredDelivery() {
        wireMock.register(WireMock.post("/test").willReturn(WireMock.ok()));
        UUID deadLetter = insertLog(subscriptionId(), "DEAD_LETTER", 500);

        String html = postForm("/ui/deliveries/" + deadLetter + "/replay", "");

        assertThat(html).contains("Delivery queued for replay");
        Awaitility.await().atMost(60, TimeUnit.SECONDS).untilAsserted(() -> assertThat(jdbcTemplate.queryForObject(
                "select status from delivery where id = ?", String.class, deadLetter)).isEqualTo("SUCCESS"));
        wireMock.verifyThat(1, WireMock.postRequestedFor(WireMock.urlEqualTo("/test")));
    }

    @Test
    void shouldRenderTheErrorPageForAnUnknownSubscription() {
        assertThat(getErrorHtml("/ui/subscriptions/" + UUID.randomUUID(), 404))
                .contains("<title>404 · Hooks Foundry</title>", "does not exist anymore", "Back to the console");
        assertThat(getErrorHtml("/ui/deliveries/" + UUID.randomUUID(), 404)).contains("404");
    }

    @Test
    void shouldRenderTheErrorPageForAMalformedId() {
        assertThat(getErrorHtml("/ui/subscriptions/not-a-uuid", 400)).contains("<title>400 · Hooks Foundry</title>");
    }

    @Test
    void shouldKeepProblemDetailsForTheRestApi() {
        restTestClient.get().uri("/tenants/acme/subscriptions/{id}", UUID.randomUUID())
                .accept(MediaType.TEXT_HTML, MediaType.APPLICATION_JSON)
                .exchange()
                .expectStatus().isNotFound()
                .expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }

    /** As a browser asks for a page. */
    private String getErrorHtml(String uri, int status) {
        String html = restTestClient.get().uri(uri)
                .accept(MediaType.TEXT_HTML)
                .exchange()
                .expectStatus().isEqualTo(status)
                .expectHeader().contentTypeCompatibleWith(MediaType.TEXT_HTML)
                .returnResult(String.class).getResponseBody();
        return Objects.requireNonNull(html);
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
        UUID event = UUID.randomUUID();
        jdbcTemplate.update("insert into event (id, type, connector, payload) values (?, 'order.created', 'main', '{\"id\": 1}')",
                event);
        jdbcTemplate.update("""
                        insert into delivery (id, webhook_id, event_id, subscription_id, destination, status,
                            attempt_count, cycle_attempt, last_http_status, signature)
                        values (?, ?, ?, ?, 'http://localhost:8888/test', ?, 1, 1, ?, 'v1,abc')""",
                id, UUID.randomUUID(), event, subscriptionId, status, httpStatus);
        return id;
    }
}
