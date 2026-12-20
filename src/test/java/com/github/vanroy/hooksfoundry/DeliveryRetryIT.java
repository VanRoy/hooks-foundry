package com.github.vanroy.hooksfoundry;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Kafka connectors: deliveries are attempted while the input record is consumed; failed ones are
 * retried per delivery, without blocking, through the retry topics, then dead-lettered in the log.
 * Every test uses its own tenant so that subscriptions of other tests never match.
 */
class DeliveryRetryIT extends AbstractIntegrationTest {

    private static final String SECRET = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String tenant;

    @BeforeEach
    void newTenant() {
        this.tenant = "tenant-" + UUID.randomUUID();
    }

    @Test
    void shouldRetryTransientFailureUntilSuccess() {
        UUID subscription = subscription("/flaky", "enabled");
        wireMock.register(post("/flaky").inScenario("flaky").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503)).willSetStateTo("recovered"));
        wireMock.register(post("/flaky").inScenario("flaky").whenScenarioStateIs("recovered")
                .willReturn(aResponse().withStatus(200)));

        publishOrder();

        awaitLog(subscription, "SUCCESS");
        Map<String, Object> log = logOf(subscription);
        assertThat(log.get("attempt_count")).isEqualTo(2);
        assertThat(log.get("last_http_status")).isEqualTo(200);
        assertThat(wireMock.find(postRequestedFor(urlEqualTo("/flaky")))).hasSize(2);
    }

    @Test
    void shouldRetryTooManyRequests() {
        UUID subscription = subscription("/throttled", "enabled");
        wireMock.register(post("/throttled").inScenario("throttled").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1"))
                .willSetStateTo("ok"));
        wireMock.register(post("/throttled").inScenario("throttled").whenScenarioStateIs("ok")
                .willReturn(aResponse().withStatus(200)));

        publishOrder();

        awaitLog(subscription, "SUCCESS");
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(2);
    }

    @Test
    void shouldDeadLetterPermanentFailureWithoutRetrying() {
        UUID subscription = subscription("/rejecting", "enabled");
        wireMock.register(post("/rejecting").willReturn(aResponse().withStatus(400)));

        publishOrder();

        awaitLog(subscription, "DEAD_LETTER");
        Map<String, Object> log = logOf(subscription);
        assertThat(log.get("attempt_count")).isEqualTo(1);
        assertThat(log.get("last_http_status")).isEqualTo(400);
        assertThat((String) log.get("error_message")).contains("HTTP 400");
        assertThat(wireMock.find(postRequestedFor(urlEqualTo("/rejecting")))).hasSize(1);
    }

    @Test
    void shouldDeadLetterOnceRetriesAreExhausted() {
        UUID subscription = subscription("/down", "enabled");
        wireMock.register(post("/down").willReturn(aResponse().withStatus(500)));

        publishOrder();

        awaitLog(subscription, "DEAD_LETTER");
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(DELIVERY_MAX_ATTEMPTS);
        assertThat(wireMock.find(postRequestedFor(urlEqualTo("/down")))).hasSize(DELIVERY_MAX_ATTEMPTS);
    }

    @Test
    void shouldNotDelayHealthySubscriptionsWhileAnotherIsFailing() {
        UUID failing = subscription("/always-failing", "enabled");
        UUID healthy = subscription("/healthy", "enabled");
        wireMock.register(post("/always-failing").willReturn(aResponse().withStatus(500)));
        wireMock.register(post("/healthy").willReturn(aResponse().withStatus(200)));

        publishOrder();

        awaitLog(healthy, "SUCCESS");
        assertThat(logOf(healthy).get("attempt_count")).isEqualTo(1);
        awaitLog(failing, "DEAD_LETTER");
    }

    @Test
    void shouldRetryOnlyTheFailingSubscriptionOfAFanOut() {
        UUID flaky = subscription("/fan-out-flaky", "enabled");
        UUID healthy = subscription("/fan-out-healthy", "enabled");
        wireMock.register(post("/fan-out-flaky").inScenario("fan-out").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503)).willSetStateTo("recovered"));
        wireMock.register(post("/fan-out-flaky").inScenario("fan-out").whenScenarioStateIs("recovered")
                .willReturn(aResponse().withStatus(200)));
        wireMock.register(post("/fan-out-healthy").willReturn(aResponse().withStatus(200)));

        publishOrder();

        awaitLog(flaky, "SUCCESS");
        awaitLog(healthy, "SUCCESS");
        assertThat(logOf(flaky).get("attempt_count")).isEqualTo(2);
        assertThat(logOf(healthy).get("attempt_count")).isEqualTo(1);
        assertThat(wireMock.find(postRequestedFor(urlEqualTo("/fan-out-healthy")))).hasSize(1);
        assertThat(logOf(flaky).get("connector")).isEqualTo("main");
    }

    @Test
    void shouldCreateOneRetryTopicPerDelay() throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092"))) {
            Set<String> topics = admin.listTopics().names().get(30, TimeUnit.SECONDS);
            // initial-interval 200ms, x2, max 1s: 200, 400, ... (max-attempts 3 -> 2 retry tiers)
            assertThat(topics).contains("hooks-foundry.delivery-retry-200", "hooks-foundry.delivery-retry-400");
        }
    }

    @Test
    void shouldSkipDisabledSubscription() {
        subscription("/disabled", "disabled");
        UUID enabled = subscription("/enabled", "enabled");
        wireMock.register(post("/enabled").willReturn(aResponse().withStatus(200)));
        wireMock.register(post("/disabled").willReturn(aResponse().withStatus(200)));

        publishOrder();

        awaitLog(enabled, "SUCCESS");
        assertThat(wireMock.find(postRequestedFor(urlEqualTo("/disabled")))).isEmpty();
    }

    @Test
    void shouldSendVerifiableStandardWebhooksSignature() throws Exception {
        UUID subscription = subscription("/signed", "enabled");
        wireMock.register(post("/signed").willReturn(aResponse().withStatus(200)));

        publishOrder();

        awaitLog(subscription, "SUCCESS");
        List<LoggedRequest> requests = wireMock.find(postRequestedFor(urlEqualTo("/signed")));
        assertThat(requests).hasSize(1);
        LoggedRequest request = requests.get(0);
        String id = request.getHeader("webhook-id");
        String timestamp = request.getHeader("webhook-timestamp");
        String body = request.getBodyAsString();

        Mac mac = Mac.getInstance("HmacSHA256");
        byte[] key = Base64.getDecoder().decode(SECRET.substring("whsec_".length()));
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        String expected = "v1," + Base64.getEncoder().encodeToString(
                mac.doFinal((id + "." + timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));

        assertThat(request.getHeader("webhook-signature").split(" ")).contains(expected);
        assertThat(id).isEqualTo(String.valueOf(logOf(subscription).get("event_id")));
        assertThat(request.getHeader("X-HookFoundry-Event")).isEqualTo("order.created");
    }

    @Test
    void shouldSendVerifiableAsymmetricSignature() throws Exception {
        // Created through the API: the consumer only gets the public key and the endpoint id
        Map<String, Object> created = Objects.requireNonNull(restTestClient.post()
                .uri("/tenants/{tenantId}/subscriptions", tenant)
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"url": "http://localhost:8888/ed25519", "name": "ed25519",
                         "event_types": ["order.created"], "signature_type": "asymmetric"}""")
                .exchange()
                .expectStatus().isCreated()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody());
        UUID subscription = UUID.fromString((String) Objects.requireNonNull(created.get("id")));
        String publicKey = (String) Objects.requireNonNull(created.get("public_key"));
        String endpointId = (String) Objects.requireNonNull(created.get("endpoint_id"));
        wireMock.register(post("/ed25519").willReturn(aResponse().withStatus(200)));

        publishOrder();

        awaitLog(subscription, "SUCCESS");
        LoggedRequest request = wireMock.find(postRequestedFor(urlEqualTo("/ed25519"))).get(0);
        String signature = request.getHeader("webhook-signature");
        assertThat(signature).startsWith("v2a,").doesNotContain(" ");

        String content = endpointId + "." + request.getHeader("webhook-id") + "."
                + request.getHeader("webhook-timestamp") + "." + request.getBodyAsString();
        byte[] rawPublicKey = Base64.getDecoder().decode(publicKey.substring("whpk_".length()));
        byte[] x509 = HexFormat.of().parseHex("302a300506032b6570032100" + HexFormat.of().formatHex(rawPublicKey));
        java.security.Signature verifier = java.security.Signature.getInstance("Ed25519");
        verifier.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(x509)));
        verifier.update(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        assertThat(verifier.verify(Base64.getDecoder().decode(signature.substring("v2a,".length())))).isTrue();
    }

    @Test
    void shouldReplayDeadLetteredDelivery() {
        UUID subscription = subscription("/replayed", "enabled");
        wireMock.register(post("/replayed").willReturn(aResponse().withStatus(410)));

        publishOrder();
        awaitLog(subscription, "DEAD_LETTER");

        wireMock.register(post("/replayed").willReturn(aResponse().withStatus(200)));
        UUID logId = (UUID) logOf(subscription).get("id");

        restTestClient.post()
                .uri("/tenants/{tenantId}/subscriptions/{subscriptionId}/deliveries/{deliveryId}/replay", tenant, subscription, logId)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.ACCEPTED);

        awaitLog(subscription, "SUCCESS");
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(2);
    }

    private UUID subscription(String path, String status) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO subscription(id, tenant_id, url, status, event_types, signatures)
                        VALUES (?, ?, ?, ?::subscription_status, '{"order.created"}', ?::jsonb)""",
                id, tenant, "http://localhost:8888" + path, status,
                "[{\"secret\": \"" + SECRET + "\", \"public_key\": null, \"expiration\": null}]");
        return id;
    }

    private void publishOrder() {
        publishKafkaMessage("orders", "key",
                new PublishWebhookIT.CloudEvent("order.created", new PublishWebhookIT.Event(tenant, 1234L, "Pasta")),
                Map.of("content-type", "application/json"));
    }

    private void awaitLog(UUID subscription, String status) {
        Awaitility.await()
                .pollInterval(200, TimeUnit.MILLISECONDS)
                .atMost(60, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(jdbcTemplate.queryForList(
                        "SELECT status FROM webhook_event_logs WHERE subscription_id = ?", String.class, subscription))
                        .containsExactly(status));
    }

    private Map<String, Object> logOf(UUID subscription) {
        return jdbcTemplate.queryForMap("SELECT * FROM webhook_event_logs WHERE subscription_id = ?", subscription);
    }
}
