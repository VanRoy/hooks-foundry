package com.github.vanroy.hooksfoundry;

import com.azure.storage.queue.QueueClient;
import com.azure.storage.queue.QueueClientBuilder;
import com.azure.storage.queue.QueueMessageEncoding;
import com.azure.storage.queue.models.QueueMessageItem;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Storage queue connectors against Azurite (compose.yaml, "azure" profile, started by
 * {@link AzureEmulators}), with no Kafka connector. The Event Grid connector reads Base64 messages,
 * as Event Grid writes them.
 */
// Closed after the class: its connectors keep polling the emulator otherwise, slowing down the other tests
@DirtiesContext
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "hooks-foundry.connectors.kafka=",
        "hooks-foundry.delivery.http.destinations.allow-private-networks=true",
        "hooks-foundry.connectors.storage-queue[0].name=sq-raw",
        "hooks-foundry.connectors.storage-queue[0].format=raw",
        "hooks-foundry.connectors.storage-queue[0].queue=hf-it-sq-raw",
        "hooks-foundry.connectors.storage-queue[0].connection-string=" + StorageQueueConnectorIT.CONNECTION_STRING,
        "hooks-foundry.connectors.storage-queue[0].poll-interval=200ms",
        "hooks-foundry.connectors.storage-queue[0].max-poll-interval=500ms",
        // The heartbeat test outlives it
        "hooks-foundry.connectors.storage-queue[0].visibility-timeout=4s",
        "hooks-foundry.connectors.storage-queue[1].name=sq-eventgrid",
        "hooks-foundry.connectors.storage-queue[1].format=eventgrid",
        "hooks-foundry.connectors.storage-queue[1].message-encoding=base64",
        "hooks-foundry.connectors.storage-queue[1].queue=hf-it-sq-eventgrid",
        "hooks-foundry.connectors.storage-queue[1].connection-string=" + StorageQueueConnectorIT.CONNECTION_STRING,
        "hooks-foundry.connectors.storage-queue[1].poll-interval=200ms",
        "hooks-foundry.connectors.storage-queue[1].max-poll-interval=500ms",
        // 1s, then 2s (no jitter: predictable timings)
        "hooks-foundry.delivery.retry.max-attempts=" + StorageQueueConnectorIT.MAX_ATTEMPTS,
        "hooks-foundry.delivery.retry.initial-interval=1s",
        "hooks-foundry.delivery.retry.multiplier=2.0",
        "hooks-foundry.delivery.retry.max-interval=2s",
        "hooks-foundry.delivery.retry.jitter=0",
        "hooks-foundry.delivery.http.read-timeout=10s"
})
class StorageQueueConnectorIT {

    /** Azurite's well-known development account. */
    static final String CONNECTION_STRING = "DefaultEndpointsProtocol=http;AccountName=devstoreaccount1;"
            + "AccountKey=Eby8vdM02xNOcqFlqUwJPLlmEtlCDXJ1OUzFT50uSRZ6IFsuFq2UVErCz4I6tq/K1SZFPTOtr/KBHBeksoGMGw==;"
            + "QueueEndpoint=http://127.0.0.1:10001/devstoreaccount1;";
    static final int MAX_ATTEMPTS = 3;
    private static final String SECRET = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private Queues queues;

    private WireMock wireMock;
    private RestTestClient restTestClient;
    private String tenant;

    @BeforeEach
    void setUp() {
        this.tenant = "tenant-" + UUID.randomUUID();
        this.wireMock = new WireMock("localhost", 8888);
        this.wireMock.resetRequests();
        this.wireMock.resetMappings();
        this.wireMock.resetScenarios();
        this.restTestClient = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    @Test
    void shouldDeliverRawEvents() {
        UUID subscription = subscription("/raw");
        wireMock.register(post("/raw").willReturn(aResponse().withStatus(200)));

        queues.raw.sendMessage(rawOrder(tenant));

        awaitLog(subscription, "SUCCESS");
        assertThat(logOf(subscription).get("connector")).isEqualTo("sq-raw");
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(1);
    }

    @Test
    void shouldDeliverBase64EventGridEvents() {
        UUID subscription = subscription("/eventgrid");
        wireMock.register(post("/eventgrid").willReturn(aResponse().withStatus(200)));

        queues.eventGrid.sendMessage("""
                {"id": "%s", "topic": "/subscriptions/s/resourceGroups/rg/providers/Microsoft.EventGrid/topics/shop",
                 "subject": "orders/1234", "eventType": "order.created", "eventTime": "2026-12-20T10:00:00Z",
                 "dataVersion": "1", "metadataVersion": "1", "data": %s}""".formatted(UUID.randomUUID(), orderJson(tenant)));

        awaitLog(subscription, "SUCCESS");
        assertThat(logOf(subscription).get("connector")).isEqualTo("sq-eventgrid");
    }

    @Test
    void shouldRetryOnlyTheFailingSubscriptionOfAFanOut() {
        UUID flaky = subscription("/flaky");
        UUID healthy = subscription("/healthy");
        wireMock.register(post("/flaky").inScenario("flaky").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503)).willSetStateTo("recovered"));
        wireMock.register(post("/flaky").inScenario("flaky").whenScenarioStateIs("recovered")
                .willReturn(aResponse().withStatus(200)));
        wireMock.register(post("/healthy").willReturn(aResponse().withStatus(200)));

        queues.raw.sendMessage(rawOrder(tenant));

        awaitLog(flaky, "SUCCESS");
        assertThat(logOf(flaky).get("attempt_count")).isEqualTo(2);
        assertThat(wireMock.find(postRequestedFor(urlEqualTo("/healthy")))).hasSize(1);
    }

    @Test
    void shouldDeadLetterOnceRetriesAreExhausted() {
        UUID subscription = subscription("/down");
        wireMock.register(post("/down").willReturn(aResponse().withStatus(500)));

        queues.raw.sendMessage(rawOrder(tenant));

        awaitLog(subscription, "DEAD_LETTER");
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(MAX_ATTEMPTS);
        Awaitility.await().during(Duration.ofSeconds(4)).atMost(Duration.ofSeconds(6)).untilAsserted(() ->
                assertThat(wireMock.find(postRequestedFor(urlEqualTo("/down")))).hasSize(MAX_ATTEMPTS));
    }

    @Test
    void shouldKeepTheMessageInvisibleWhileItIsProcessed() {
        UUID subscription = subscription("/slow");
        // Slower than the 4s visibility timeout: the heartbeat must extend it
        wireMock.register(post("/slow").willReturn(aResponse().withStatus(200).withFixedDelay(7_000)));

        queues.raw.sendMessage(rawOrder(tenant));

        awaitLog(subscription, "SUCCESS");
        Awaitility.await().during(Duration.ofSeconds(5)).atMost(Duration.ofSeconds(7)).untilAsserted(() ->
                assertThat(wireMock.find(postRequestedFor(urlEqualTo("/slow")))).hasSize(1));
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(1);
    }

    @Test
    void shouldReplayThroughTheConnectorQueue() {
        UUID subscription = subscription("/replayed");
        wireMock.register(post("/replayed").willReturn(aResponse().withStatus(410)));

        queues.raw.sendMessage(rawOrder(tenant));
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
    void shouldMovePoisonMessagesToThePoisonQueue() {
        String marker = "not json " + UUID.randomUUID();

        queues.raw.sendMessage(marker);

        List<String> poisoned = new ArrayList<>();
        Awaitility.await().atMost(30, TimeUnit.SECONDS).untilAsserted(() -> {
            for (QueueMessageItem item : queues.rawPoison.receiveMessages(32)) {
                poisoned.add(item.getBody().toString());
                queues.rawPoison.deleteMessage(item.getMessageId(), item.getPopReceipt());
            }
            assertThat(poisoned).contains(marker);
        });
    }

    // ---------- helpers ----------

    private static String orderJson(String tenant) {
        return """
                {"clientId": "%s", "orderId": 1234, "productName": "Pasta"}""".formatted(tenant);
    }

    private static String rawOrder(String tenant) {
        return """
                {"type": "order.created", "data": %s}""".formatted(orderJson(tenant));
    }

    private UUID subscription(String path) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO subscription(id, tenant_id, url, status, event_types, signatures)
                        VALUES (?, ?, ?, 'enabled'::subscription_status, '{"order.created"}', ?::jsonb)""",
                id, tenant, "http://localhost:8888" + path,
                "[{\"secret\": \"" + SECRET + "\", \"public_key\": null, \"expiration\": null}]");
        return id;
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

    /** Queues created (and emptied) before the connectors start: they fail fast on a missing queue. */
    @TestConfiguration(proxyBeanMethods = false)
    static class StorageQueueSetup {

        @Bean
        Queues queues() {
            AzureEmulators.startAzurite();
            return new Queues(queue("hf-it-sq-raw", QueueMessageEncoding.NONE),
                    queue("hf-it-sq-raw-poison", QueueMessageEncoding.NONE),
                    queue("hf-it-sq-eventgrid", QueueMessageEncoding.BASE64),
                    queue("hf-it-sq-eventgrid-poison", QueueMessageEncoding.BASE64));
        }

        private static QueueClient queue(String name, QueueMessageEncoding encoding) {
            QueueClient client = new QueueClientBuilder().connectionString(CONNECTION_STRING).queueName(name)
                    .messageEncoding(encoding).buildClient();
            client.createIfNotExists();
            client.clearMessages();
            return client;
        }
    }

    record Queues(QueueClient raw, QueueClient rawPoison, QueueClient eventGrid, QueueClient eventGridPoison) {
    }
}
