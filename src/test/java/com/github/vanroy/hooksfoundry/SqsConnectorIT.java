package com.github.vanroy.hooksfoundry;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.test.web.servlet.client.RestTestClient;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;
import software.amazon.awssdk.services.eventbridge.model.PutEventsRequestEntry;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * SQS connectors against the AWS Emulator (compose.yaml), with no Kafka connector at all:
 * deliveries are attempted straight from the SQS messages, and retried by hiding the message
 * (visibility timeout). One connector per input format; EventBridge and SNS go through real
 * rule / subscription deliveries to the queues.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        // No Kafka connector: an empty value replaces the packaged list
        "hooks-foundry.connectors.kafka=",
        // WireMock runs on localhost
        "hooks-foundry.delivery.http.destinations.allow-private-networks=true",
        "spring.ssl.bundle.jks.aws-emulator.truststore.location=file:build/aws-emulator/9297/truststore.p12",
        "spring.ssl.bundle.jks.aws-emulator.truststore.type=PKCS12",
        "hooks-foundry.connectors.sqs[0].name=sqs-raw",
        "hooks-foundry.connectors.sqs[0].format=raw",
        "hooks-foundry.connectors.sqs[0].queue-url=" + SqsConnectorIT.QUEUE_URL_PREFIX + "hf-it-raw",
        "hooks-foundry.connectors.sqs[0].dlq-queue-url=" + SqsConnectorIT.QUEUE_URL_PREFIX + "hf-it-poison",
        "hooks-foundry.connectors.sqs[1].name=sqs-sns",
        "hooks-foundry.connectors.sqs[1].format=sns",
        "hooks-foundry.connectors.sqs[1].queue-url=" + SqsConnectorIT.QUEUE_URL_PREFIX + "hf-it-sns",
        "hooks-foundry.connectors.sqs[2].name=sqs-eventbridge",
        "hooks-foundry.connectors.sqs[2].format=eventbridge",
        "hooks-foundry.connectors.sqs[2].queue-url=" + SqsConnectorIT.QUEUE_URL_PREFIX + "hf-it-eventbridge",
        "hooks-foundry.connectors.sqs[3].name=sqs-cloudevents",
        "hooks-foundry.connectors.sqs[3].format=cloudevents",
        "hooks-foundry.connectors.sqs[3].queue-url=" + SqsConnectorIT.QUEUE_URL_PREFIX + "hf-it-cloudevents",
        "hooks-foundry.connectors.sqs[0].endpoint=" + SqsConnectorIT.ENDPOINT,
        "hooks-foundry.connectors.sqs[1].endpoint=" + SqsConnectorIT.ENDPOINT,
        "hooks-foundry.connectors.sqs[2].endpoint=" + SqsConnectorIT.ENDPOINT,
        "hooks-foundry.connectors.sqs[3].endpoint=" + SqsConnectorIT.ENDPOINT,
        "hooks-foundry.connectors.sqs[0].ssl-bundle=aws-emulator",
        "hooks-foundry.connectors.sqs[1].ssl-bundle=aws-emulator",
        "hooks-foundry.connectors.sqs[2].ssl-bundle=aws-emulator",
        "hooks-foundry.connectors.sqs[3].ssl-bundle=aws-emulator",
        // Short polls (fast shutdown) and a short visibility (the heartbeat test outlives it)
        "hooks-foundry.connectors.sqs[0].wait-time=1s",
        "hooks-foundry.connectors.sqs[1].wait-time=1s",
        "hooks-foundry.connectors.sqs[2].wait-time=1s",
        "hooks-foundry.connectors.sqs[3].wait-time=1s",
        "hooks-foundry.connectors.sqs[0].visibility-timeout=4s",
        // 1s, then 2s (no jitter: predictable timings)
        "hooks-foundry.delivery.retry.max-attempts=" + SqsConnectorIT.MAX_ATTEMPTS,
        "hooks-foundry.delivery.retry.initial-interval=1s",
        "hooks-foundry.delivery.retry.multiplier=2.0",
        "hooks-foundry.delivery.retry.max-interval=2s",
        "hooks-foundry.delivery.retry.jitter=0",
        "hooks-foundry.delivery.http.read-timeout=10s"
})
class SqsConnectorIT {

    static final String ENDPOINT = "https://127.0.0.1:9297";
    static final String QUEUE_URL_PREFIX = ENDPOINT + "/000000000000/";
    static final int MAX_ATTEMPTS = 3;
    private static final String SECRET = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";

    @LocalServerPort
    private int port;

    @Autowired
    private ApplicationContext context;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private AwsResources aws;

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
    void shouldNotNeedKafka() {
        assertThat(context.getBeansOfType(KafkaTemplate.class)).isEmpty();
        assertThat(context.getBeansOfType(KafkaAdmin.class)).isEmpty();
        assertThat(context.getBeansOfType(MessageListenerContainer.class)).isEmpty();
    }

    @Test
    void shouldDeliverEventBridgeEventsRoutedByARule() {
        UUID subscription = subscription("/eventbridge");
        wireMock.register(post("/eventbridge").willReturn(aResponse().withStatus(200)));

        aws.eventBridge.putEvents(request -> request.entries(PutEventsRequestEntry.builder()
                .source("com.example.orders")
                .detailType("order.created")
                .detail(orderJson(tenant))
                .build()));

        awaitLog(subscription, "SUCCESS");
        assertThat(wireMock.find(postRequestedFor(urlEqualTo("/eventbridge"))
                .withRequestBody(equalToJson("""
                        {"order_id": 1234, "completed": true, "product_name": "Pasta"}""")))).hasSize(1);
        assertThat(logOf(subscription).get("connector")).isEqualTo("sqs-eventbridge");
    }

    @Test
    void shouldDeliverSnsNotifications() {
        UUID subscription = subscription("/sns");
        wireMock.register(post("/sns").willReturn(aResponse().withStatus(200)));

        aws.sns.publish(request -> request.topicArn(aws.topicArn).message(rawOrder(tenant)));

        awaitLog(subscription, "SUCCESS");
        assertThat(logOf(subscription).get("connector")).isEqualTo("sqs-sns");
    }

    @Test
    void shouldDeliverStructuredCloudEvents() {
        UUID subscription = subscription("/cloudevents");
        wireMock.register(post("/cloudevents").willReturn(aResponse().withStatus(200)));

        send("hf-it-cloudevents", """
                {"specversion": "1.0", "id": "%s", "source": "/orders", "type": "order.created",
                 "data": %s}""".formatted(UUID.randomUUID(), orderJson(tenant)));

        awaitLog(subscription, "SUCCESS");
    }

    @Test
    void shouldDeliverRawEvents() {
        UUID subscription = subscription("/raw");
        wireMock.register(post("/raw").willReturn(aResponse().withStatus(200)));

        send("hf-it-raw", rawOrder(tenant));

        awaitLog(subscription, "SUCCESS");
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(1);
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

        send("hf-it-raw", rawOrder(tenant));

        awaitLog(flaky, "SUCCESS");
        assertThat(logOf(flaky).get("attempt_count")).isEqualTo(2);
        assertThat(logOf(healthy).get("status")).isEqualTo("SUCCESS");
        // The message was received twice, but the healthy subscription was not called again
        assertThat(wireMock.find(postRequestedFor(urlEqualTo("/healthy")))).hasSize(1);
    }

    @Test
    void shouldWaitForRetryAfter() {
        UUID subscription = subscription("/throttled");
        wireMock.register(post("/throttled").inScenario("throttled").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "4")).willSetStateTo("ok"));
        wireMock.register(post("/throttled").inScenario("throttled").whenScenarioStateIs("ok")
                .willReturn(aResponse().withStatus(200)));

        send("hf-it-raw", rawOrder(tenant));

        awaitLog(subscription, "SUCCESS");
        List<LoggedRequest> requests = wireMock.find(postRequestedFor(urlEqualTo("/throttled")));
        assertThat(requests).hasSize(2);
        long waited = requests.get(1).getLoggedDate().getTime() - requests.get(0).getLoggedDate().getTime();
        assertThat(waited).isGreaterThanOrEqualTo(3_900); // 4s asked, above the 1s of the schedule
    }

    @Test
    void shouldDeadLetterOnceRetriesAreExhausted() {
        UUID subscription = subscription("/down");
        wireMock.register(post("/down").willReturn(aResponse().withStatus(500)));

        send("hf-it-raw", rawOrder(tenant));

        awaitLog(subscription, "DEAD_LETTER");
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(MAX_ATTEMPTS);
        // The message was deleted: no attempt beyond the budget
        Awaitility.await().during(Duration.ofSeconds(4)).atMost(Duration.ofSeconds(6)).untilAsserted(() ->
                assertThat(wireMock.find(postRequestedFor(urlEqualTo("/down")))).hasSize(MAX_ATTEMPTS));
    }

    @Test
    void shouldDeadLetterPermanentFailureWithoutRetrying() {
        UUID subscription = subscription("/rejecting");
        wireMock.register(post("/rejecting").willReturn(aResponse().withStatus(400)));

        send("hf-it-raw", rawOrder(tenant));

        awaitLog(subscription, "DEAD_LETTER");
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(1);
    }

    @Test
    void shouldKeepTheMessageInvisibleWhileItIsProcessed() {
        UUID subscription = subscription("/slow");
        // Slower than the 4s visibility timeout of the queue: the heartbeat must extend it
        wireMock.register(post("/slow").willReturn(aResponse().withStatus(200).withFixedDelay(7_000)));

        send("hf-it-raw", rawOrder(tenant));

        awaitLog(subscription, "SUCCESS");
        Awaitility.await().during(Duration.ofSeconds(5)).atMost(Duration.ofSeconds(7)).untilAsserted(() ->
                assertThat(wireMock.find(postRequestedFor(urlEqualTo("/slow")))).hasSize(1));
        assertThat(logOf(subscription).get("attempt_count")).isEqualTo(1);
    }

    @Test
    void shouldReplayThroughTheConnectorQueue() {
        UUID subscription = subscription("/replayed");
        wireMock.register(post("/replayed").willReturn(aResponse().withStatus(410)));

        send("hf-it-raw", rawOrder(tenant));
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
    void shouldDeliverAnEventOnceWhenItIsSentTwice() {
        UUID subscription = subscription("/once");
        wireMock.register(post("/once").willReturn(aResponse().withStatus(200)));
        String event = """
                {"version": "0", "id": "%s", "detail-type": "order.created", "source": "com.example.orders",
                 "account": "000000000000", "time": "2026-12-19T10:00:00Z", "region": "us-east-1",
                 "resources": [], "detail": %s}""".formatted(UUID.randomUUID(), orderJson(tenant));

        send("hf-it-eventbridge", event);
        awaitLog(subscription, "SUCCESS");
        send("hf-it-eventbridge", event);

        Awaitility.await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(wireMock.find(postRequestedFor(urlEqualTo("/once")))).hasSize(1));
        assertThat(jdbcTemplate.queryForList("SELECT id FROM webhook_event_logs WHERE subscription_id = ?",
                subscription)).hasSize(1);
    }

    @Test
    void shouldMovePoisonMessagesToTheDeadLetterQueue() {
        String marker = "not json " + UUID.randomUUID();

        send("hf-it-raw", marker);

        Awaitility.await().atMost(30, TimeUnit.SECONDS).untilAsserted(() -> {
            List<Message> messages = aws.sqs.receiveMessage(request -> request
                    .queueUrl(QUEUE_URL_PREFIX + "hf-it-poison")
                    .maxNumberOfMessages(10)
                    .waitTimeSeconds(1)
                    .messageAttributeNames("All")).messages();
            assertThat(messages).anySatisfy(m -> {
                assertThat(m.body()).isEqualTo(marker);
                assertThat(m.messageAttributes()).containsKey("hf-error");
                assertThat(Objects.requireNonNull(m.messageAttributes().get("hf-error")).stringValue())
                        .contains("not valid JSON");
            });
        });
    }

    // ---------- helpers ----------

    private void send(String queue, String body) {
        aws.sqs.sendMessage(request -> request.queueUrl(QUEUE_URL_PREFIX + queue).messageBody(body));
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
     * Queues, SNS topic and EventBridge rule, created while the context starts: before the
     * connectors start polling (they fail fast on a missing queue). The emulator keeps its state
     * while it runs, so creation is idempotent and leftover messages are purged.
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class AwsSetup {

        @Bean
        AwsResources awsResources(SslBundles sslBundles) {
            SdkHttpClient http = UrlConnectionHttpClient.builder()
                    .tlsTrustManagersProvider(() -> sslBundles.getBundle("aws-emulator").getManagers().getTrustManagers())
                    .build();
            URI endpoint = URI.create(ENDPOINT);
            var sqs = SqsClient.builder().httpClient(http).endpointOverride(endpoint).region(Region.US_EAST_1).build();
            var sns = SnsClient.builder().httpClient(http).endpointOverride(endpoint).region(Region.US_EAST_1).build();
            var eventBridge = EventBridgeClient.builder().httpClient(http).endpointOverride(endpoint)
                    .region(Region.US_EAST_1).build();

            createQueue(sqs, "hf-it-redrive-dlq", Map.of());
            createQueue(sqs, "hf-it-poison", Map.of());
            // Safety net only: the connector dead-letters after max-attempts receives, well before 10
            String redrive = """
                    {"deadLetterTargetArn": "arn:aws:sqs:us-east-1:000000000000:hf-it-redrive-dlq", "maxReceiveCount": "10"}""";
            for (String queue : List.of("hf-it-raw", "hf-it-sns", "hf-it-eventbridge", "hf-it-cloudevents")) {
                createQueue(sqs, queue, Map.of(QueueAttributeName.REDRIVE_POLICY, redrive));
            }

            String topicArn = sns.createTopic(request -> request.name("hf-it-orders")).topicArn();
            allowSendFrom(sqs, "hf-it-sns", "sns.amazonaws.com", topicArn);
            sns.subscribe(request -> request.topicArn(topicArn).protocol("sqs")
                    .endpoint("arn:aws:sqs:us-east-1:000000000000:hf-it-sns"));

            String ruleArn = eventBridge.putRule(request -> request.name("hf-it-orders")
                    .eventPattern("{\"source\": [\"com.example.orders\"]}")).ruleArn();
            allowSendFrom(sqs, "hf-it-eventbridge", "events.amazonaws.com", ruleArn);
            eventBridge.putTargets(request -> request.rule("hf-it-orders").targets(target -> target
                    .id("hooks-foundry").arn("arn:aws:sqs:us-east-1:000000000000:hf-it-eventbridge")));

            return new AwsResources(sqs, sns, eventBridge, topicArn);
        }

        private static void createQueue(SqsClient sqs, String name, Map<QueueAttributeName, String> attributes) {
            String url = sqs.createQueue(request -> request.queueName(name).attributes(attributes)).queueUrl();
            sqs.purgeQueue(request -> request.queueUrl(url));
        }

        /** As on AWS, SNS and EventBridge only deliver to a queue whose policy allows them. */
        private static void allowSendFrom(SqsClient sqs, String queue, String service, String sourceArn) {
            String policy = """
                    {"Version": "2012-10-17", "Statement": [{"Effect": "Allow",
                      "Principal": {"Service": "%s"}, "Action": "sqs:SendMessage",
                      "Resource": "arn:aws:sqs:us-east-1:000000000000:%s",
                      "Condition": {"ArnEquals": {"aws:SourceArn": "%s"}}}]}""".formatted(service, queue, sourceArn);
            sqs.setQueueAttributes(request -> request.queueUrl(QUEUE_URL_PREFIX + queue)
                    .attributes(Map.of(QueueAttributeName.POLICY, policy)));
        }
    }

    record AwsResources(SqsClient sqs, SnsClient sns, EventBridgeClient eventBridge, String topicArn) {
    }
}
