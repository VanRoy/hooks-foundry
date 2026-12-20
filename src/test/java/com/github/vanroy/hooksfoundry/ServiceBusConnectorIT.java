package com.github.vanroy.hooksfoundry;

import com.azure.core.util.BinaryData;
import com.azure.messaging.servicebus.ServiceBusClientBuilder;
import com.azure.messaging.servicebus.ServiceBusMessage;
import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
import com.azure.messaging.servicebus.ServiceBusReceiverClient;
import com.azure.messaging.servicebus.ServiceBusSenderClient;
import com.azure.messaging.servicebus.models.ServiceBusReceiveMode;
import com.azure.messaging.servicebus.models.SubQueue;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Service Bus connectors against the Service Bus emulator (compose.yaml, "azure" profile, started by {@link AzureEmulators}), with no
 * Kafka connector. Queues are declared in docker/servicebus-emulator/Config.json; the raw one has a
 * 5s lock, which the slow-endpoint test outlives.
 */
// Closed after the class: its connectors keep polling the emulator otherwise, slowing down the other tests
@DirtiesContext
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "hooks-foundry.connectors.kafka=",
        "hooks-foundry.delivery.http.destinations.allow-private-networks=true",
        "hooks-foundry.connectors.service-bus[0].name=sb-raw",
        "hooks-foundry.connectors.service-bus[0].format=raw",
        "hooks-foundry.connectors.service-bus[0].queue=hf-it-sb-raw",
        "hooks-foundry.connectors.service-bus[0].connection-string=" + ServiceBusConnectorIT.CONNECTION_STRING,
        "hooks-foundry.connectors.service-bus[1].name=sb-eventgrid",
        "hooks-foundry.connectors.service-bus[1].format=eventgrid",
        "hooks-foundry.connectors.service-bus[1].queue=hf-it-sb-eventgrid",
        "hooks-foundry.connectors.service-bus[1].connection-string=" + ServiceBusConnectorIT.CONNECTION_STRING,
        // 1s, then 2s (no jitter: predictable timings)
        "hooks-foundry.delivery.retry.max-attempts=" + ServiceBusConnectorIT.MAX_ATTEMPTS,
        "hooks-foundry.delivery.retry.initial-interval=1s",
        "hooks-foundry.delivery.retry.multiplier=2.0",
        "hooks-foundry.delivery.retry.max-interval=2s",
        "hooks-foundry.delivery.retry.jitter=0",
        "hooks-foundry.delivery.http.read-timeout=15s"
})
class ServiceBusConnectorIT {

    static final String CONNECTION_STRING = "Endpoint=sb://localhost;SharedAccessKeyName=RootManageSharedAccessKey;"
            + "SharedAccessKey=SAS_KEY_VALUE;UseDevelopmentEmulator=true;";
    static final int MAX_ATTEMPTS = 3;
    private static final String SECRET = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private ServiceBusClients clients;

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

    @AfterAll
    void closeClients() {
        clients.close();
    }

    @Test
    void shouldDeliverRawEvents() {
        UUID subscription = subscription("/raw");
        wireMock.register(post("/raw").willReturn(aResponse().withStatus(200)));

        send("hf-it-sb-raw", rawOrder(tenant));

        awaitLog(subscription, "SUCCESS");
        assertThat(logOf(subscription).get("connector")).isEqualTo("sb-raw");
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(1);
    }

    @Test
    void shouldDeliverEventGridEventsOnce() {
        UUID subscription = subscription("/eventgrid");
        wireMock.register(post("/eventgrid").willReturn(aResponse().withStatus(200)));
        String event = """
                {"id": "%s", "topic": "/subscriptions/s/resourceGroups/rg/providers/Microsoft.EventGrid/topics/shop",
                 "subject": "orders/1234", "eventType": "order.created", "eventTime": "2026-12-20T10:00:00Z",
                 "dataVersion": "1", "metadataVersion": "1", "data": %s}""".formatted(UUID.randomUUID(), orderJson(tenant));

        send("hf-it-sb-eventgrid", event);
        awaitLog(subscription, "SUCCESS");
        // Event Grid delivers at least once: the same event id is not delivered twice
        send("hf-it-sb-eventgrid", event);

        Awaitility.await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(wireMock.find(postRequestedFor(urlEqualTo("/eventgrid")))).hasSize(1));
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

        send("hf-it-sb-raw", rawOrder(tenant));

        awaitLog(flaky, "SUCCESS");
        assertThat(logOf(flaky).get("attempt_count")).isEqualTo(2);
        assertThat(wireMock.find(postRequestedFor(urlEqualTo("/healthy")))).hasSize(1);
        List<LoggedRequest> requests = wireMock.find(postRequestedFor(urlEqualTo("/flaky")));
        long waited = requests.get(1).getLoggedDate().getTime() - requests.get(0).getLoggedDate().getTime();
        assertThat(waited).isGreaterThanOrEqualTo(900); // the scheduled copy waited for the 1s retry delay
    }

    @Test
    void shouldDeadLetterOnceRetriesAreExhausted() {
        UUID subscription = subscription("/down");
        wireMock.register(post("/down").willReturn(aResponse().withStatus(500)));

        send("hf-it-sb-raw", rawOrder(tenant));

        awaitLog(subscription, "DEAD_LETTER");
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(MAX_ATTEMPTS);
        Awaitility.await().during(Duration.ofSeconds(4)).atMost(Duration.ofSeconds(6)).untilAsserted(() ->
                assertThat(wireMock.find(postRequestedFor(urlEqualTo("/down")))).hasSize(MAX_ATTEMPTS));
    }

    @Test
    void shouldKeepTheMessageLockedWhileItIsProcessed() {
        UUID subscription = subscription("/slow");
        // Slower than the 5s lock of the queue: the processor must renew it
        wireMock.register(post("/slow").willReturn(aResponse().withStatus(200).withFixedDelay(8_000)));

        send("hf-it-sb-raw", rawOrder(tenant));

        awaitLog(subscription, "SUCCESS");
        Awaitility.await().during(Duration.ofSeconds(6)).atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(wireMock.find(postRequestedFor(urlEqualTo("/slow")))).hasSize(1));
    }

    @Test
    void shouldReplayThroughTheConnectorQueue() {
        UUID subscription = subscription("/replayed");
        wireMock.register(post("/replayed").willReturn(aResponse().withStatus(410)));

        send("hf-it-sb-raw", rawOrder(tenant));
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
    void shouldMovePoisonMessagesToTheDeadLetterSubqueue() {
        String marker = "not json " + UUID.randomUUID();

        send("hf-it-sb-raw", marker);

        List<ServiceBusReceivedMessage> deadLettered = new ArrayList<>();
        Awaitility.await().atMost(30, TimeUnit.SECONDS).untilAsserted(() -> {
            clients.deadLetters.receiveMessages(10, Duration.ofSeconds(1)).forEach(deadLettered::add);
            assertThat(deadLettered).anySatisfy(m -> {
                assertThat(m.getBody().toString()).isEqualTo(marker);
                assertThat(m.getDeadLetterReason()).isEqualTo("Unprocessable");
                assertThat(m.getDeadLetterErrorDescription()).contains("not valid JSON");
            });
        });
    }

    // ---------- helpers ----------

    private void send(String queue, String body) {
        clients.sender(queue).sendMessage(new ServiceBusMessage(BinaryData.fromString(body)));
    }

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

    /**
     * Starts the emulator before the connectors start, and drains the dead-letter subqueue left by earlier runs.
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class ServiceBusSetup {

        @Bean
        ServiceBusClients serviceBusClients() {
            AzureEmulators.startServiceBus();
            ServiceBusClientBuilder builder = new ServiceBusClientBuilder().connectionString(CONNECTION_STRING);
            ServiceBusReceiverClient deadLetters = builder.receiver().queueName("hf-it-sb-raw")
                    .subQueue(SubQueue.DEAD_LETTER_QUEUE)
                    .receiveMode(ServiceBusReceiveMode.RECEIVE_AND_DELETE)
                    .buildClient();
            while (deadLetters.receiveMessages(50, Duration.ofSeconds(1)).stream().findAny().isPresent()) {
                // drained
            }
            return new ServiceBusClients(builder, deadLetters);
        }
    }

    static final class ServiceBusClients implements AutoCloseable {
        private final ServiceBusClientBuilder builder;
        private final Map<String, ServiceBusSenderClient> senders = new ConcurrentHashMap<>();
        final ServiceBusReceiverClient deadLetters;

        ServiceBusClients(ServiceBusClientBuilder builder, ServiceBusReceiverClient deadLetters) {
            this.builder = builder;
            this.deadLetters = deadLetters;
        }

        ServiceBusSenderClient sender(String queue) {
            return senders.computeIfAbsent(queue, q -> builder.sender().queueName(q).buildClient());
        }

        @Override
        public void close() {
            senders.values().forEach(ServiceBusSenderClient::close);
            deadLetters.close();
        }
    }
}
