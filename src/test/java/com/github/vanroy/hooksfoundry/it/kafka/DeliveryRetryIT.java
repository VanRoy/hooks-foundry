package com.github.vanroy.hooksfoundry.it.kafka;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.vanroy.hooksfoundry.it.support.AbstractIntegrationTest;
import com.github.vanroy.hooksfoundry.it.support.TestEvents;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.github.vanroy.hooksfoundry.endpoints.messaging.InboundProcessor;
import com.github.vanroy.hooksfoundry.endpoints.messaging.input.InputFormat;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Delivery retries, through the Kafka connector: deliveries are attempted while the input record is
 * consumed; failed ones stay in the delivery log, due at their next attempt time, and are retried by the
 * dispatcher, then dead-lettered. Every test uses its own tenant so that subscriptions of other tests
 * never match.
 */
class DeliveryRetryIT extends AbstractIntegrationTest {

    @Autowired
    private InboundProcessor inboundProcessor;

    @Test
    void shouldRetryTransientFailureUntilSuccess() {
        UUID subscription = subscription("/flaky");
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
        UUID subscription = subscription("/throttled");
        wireMock.register(post("/throttled").inScenario("throttled").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1"))
                .willSetStateTo("ok"));
        wireMock.register(post("/throttled").inScenario("throttled").whenScenarioStateIs("ok")
                .willReturn(aResponse().withStatus(200)));

        publishOrder();

        awaitLog(subscription, "SUCCESS");
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(2);
        // Retry-After (1s) wins over the nominal delay (200ms ± 30%)
        List<LoggedRequest> requests = wireMock.find(postRequestedFor(urlEqualTo("/throttled")));
        assertThat(Duration.between(requests.get(0).getLoggedDate().toInstant(),
                requests.get(1).getLoggedDate().toInstant())).isGreaterThanOrEqualTo(Duration.ofMillis(900));
    }

    @Test
    void shouldKeepFailedDeliveryDueInTheDeliveryLog() {
        UUID subscription = subscription("/slow-to-recover");
        // A 503 then a long wait: the delivery stays RETRYING, due at its next attempt time
        wireMock.register(post("/slow-to-recover").inScenario("slow").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503).withHeader("Retry-After", "1")).willSetStateTo("ok"));
        wireMock.register(post("/slow-to-recover").inScenario("slow").whenScenarioStateIs("ok")
                .willReturn(aResponse().withStatus(200)));

        publishOrder();

        awaitLog(subscription, "RETRYING");
        Map<String, Object> log = logOf(subscription);
        assertThat(log.get("next_attempt_at")).isNotNull();
        assertThat(log.get("cycle_attempt")).isEqualTo(1);
        awaitLog(subscription, "SUCCESS");
        assertThat(logOf(subscription).get("next_attempt_at")).isNull();
    }

    @Test
    void shouldNotSendAgainWhenTheInputIsProcessedAgain() {
        UUID subscription = subscription("/once");
        wireMock.register(post("/once").willReturn(aResponse().withStatus(200)));
        byte[] input = rawOrder(tenant).getBytes(StandardCharsets.UTF_8);

        // Same transport id: a redelivery of the same message, e.g. after a crash before its acknowledgment
        inboundProcessor.processEvent("main", InputFormat.RAW, input, "orders/0/42");
        inboundProcessor.processEvent("main", InputFormat.RAW, input, "orders/0/42");

        awaitLog(subscription, "SUCCESS");
        assertThat(wireMock.find(postRequestedFor(urlEqualTo("/once")))).hasSize(1);
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM event WHERE id = ?", Long.class,
                logOf(subscription).get("input_event_id"))).isEqualTo(1);
    }

    @Test
    void shouldStoreThePayloadOnceForAFanOut() {
        UUID first = subscription("/fan-out-1");
        UUID second = subscription("/fan-out-2");
        wireMock.register(post("/fan-out-1").willReturn(aResponse().withStatus(200)));
        wireMock.register(post("/fan-out-2").willReturn(aResponse().withStatus(200)));

        publishOrder();

        awaitLog(first, "SUCCESS");
        awaitLog(second, "SUCCESS");
        assertThat(logOf(first).get("input_event_id")).isEqualTo(logOf(second).get("input_event_id"));
        assertThat(logOf(first).get("event_id")).isNotEqualTo(logOf(second).get("event_id"));
    }

    @Test
    void shouldDeadLetterPermanentFailureWithoutRetrying() {
        UUID subscription = subscription("/rejecting");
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
        UUID subscription = subscription("/down");
        wireMock.register(post("/down").willReturn(aResponse().withStatus(500)));

        publishOrder();

        awaitLog(subscription, "DEAD_LETTER");
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(DELIVERY_MAX_ATTEMPTS);
        assertThat(wireMock.find(postRequestedFor(urlEqualTo("/down")))).hasSize(DELIVERY_MAX_ATTEMPTS);
    }

    @Test
    void shouldDiscardPendingRetriesOfASubscriptionPausedMeanwhile() {
        UUID subscription = subscription("/paused-meanwhile");
        // Slow failure: leaves time to pause the subscription before the retry
        wireMock.register(post("/paused-meanwhile").willReturn(aResponse().withStatus(503).withFixedDelay(1000)));

        publishOrder();
        Awaitility.await().atMost(60, TimeUnit.SECONDS)
                .until(() -> !wireMock.find(postRequestedFor(urlEqualTo("/paused-meanwhile"))).isEmpty());
        jdbcTemplate.update("UPDATE subscription SET status = 'paused' WHERE id = ?", subscription);

        awaitLog(subscription, "DISCARDED");
        assertThat(wireMock.find(postRequestedFor(urlEqualTo("/paused-meanwhile")))).hasSize(1);
    }

    @Test
    void shouldNotDelayHealthySubscriptionsWhileAnotherIsFailing() {
        UUID failing = subscription("/always-failing");
        UUID healthy = subscription("/healthy");
        wireMock.register(post("/always-failing").willReturn(aResponse().withStatus(500)));
        wireMock.register(post("/healthy").willReturn(aResponse().withStatus(200)));

        publishOrder();

        awaitLog(healthy, "SUCCESS");
        assertThat(logOf(healthy).get("attempt_count")).isEqualTo(1);
        awaitLog(failing, "DEAD_LETTER");
    }

    @Test
    void shouldRetryOnlyTheFailingSubscriptionOfAFanOut() {
        UUID flaky = subscription("/fan-out-flaky");
        UUID healthy = subscription("/fan-out-healthy");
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
    void shouldSkipDisabledSubscription() {
        subscription("/disabled", "disabled");
        UUID enabled = subscription("/enabled");
        wireMock.register(post("/enabled").willReturn(aResponse().withStatus(200)));
        wireMock.register(post("/disabled").willReturn(aResponse().withStatus(200)));

        publishOrder();

        awaitLog(enabled, "SUCCESS");
        assertThat(wireMock.find(postRequestedFor(urlEqualTo("/disabled")))).isEmpty();
    }

    @Test
    void shouldSendVerifiableStandardWebhooksSignature() throws Exception {
        UUID subscription = subscription("/signed");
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
        UUID subscription = subscription("/replayed");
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

    @Test
    void shouldReplayDeliveryOfAConnectorNoLongerConfigured() {
        UUID subscription = subscription("/replayed-removed");
        wireMock.register(post("/replayed-removed").willReturn(aResponse().withStatus(200)));
        UUID event = UUID.randomUUID();
        UUID delivery = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO event (id, type, connector, payload) VALUES (?, 'order.created', 'removed', '{}')",
                event);
        jdbcTemplate.update("""
                        INSERT INTO delivery (id, webhook_id, event_id, subscription_id, destination, status, attempt_count,
                                              cycle_attempt, last_http_status, error_message)
                        VALUES (?, ?, ?, ?, 'http://localhost:8888/replayed-removed', 'DEAD_LETTER', 3, 3, 500, 'HTTP 500')""",
                delivery, UUID.randomUUID(), event, subscription);

        restTestClient.post()
                .uri("/tenants/{tenantId}/subscriptions/{subscriptionId}/deliveries/{deliveryId}/replay", tenant, subscription, delivery)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.ACCEPTED);

        awaitLog(subscription, "SUCCESS");
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(4);
    }

    private void publishOrder() {
        publishKafkaMessage("orders", "key",
                new TestEvents.CloudEvent("order.created", new TestEvents.Event(tenant, 1234L, "Pasta")),
                Map.of("content-type", "application/json"));
    }
}
