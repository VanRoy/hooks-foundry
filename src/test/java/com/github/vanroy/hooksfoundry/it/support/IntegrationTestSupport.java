package com.github.vanroy.hooksfoundry.it.support;

import com.github.tomakehurst.wiremock.client.WireMock;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What every integration test needs, whatever its application context: the REST client of the
 * running application, the WireMock receiver (localhost:8888), the database, and the helpers to
 * subscribe to {@code order.created} and await its delivery log.
 * <p>
 * No {@code @SpringBootTest} here: {@link AbstractIntegrationTest} declares the shared (Kafka)
 * context, each connector test its own.
 */
public abstract class IntegrationTestSupport {

    /** Signing secret of the subscriptions created by {@link #subscription(String)}. */
    protected static final String SECRET = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";

    @LocalServerPort
    protected int port;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    protected RestTestClient restTestClient;
    protected WireMock wireMock;

    /**
     * A fresh tenant for each test: subscriptions of other tests never match its events.
     */
    protected String tenant;

    @BeforeEach
    void setUpIntegrationTestSupport() {
        this.tenant = "tenant-" + UUID.randomUUID();
        this.restTestClient = RestTestClient.bindToServer()
                .baseUrl("http://localhost:" + port)
                .build();
        this.wireMock = new WireMock("localhost", 8888);
        this.wireMock.resetRequests();
        this.wireMock.resetMappings();
        this.wireMock.resetScenarios();
    }

    /** An enabled subscription of the test tenant to {@code order.created}, delivered to WireMock at {@code path}. */
    protected UUID subscription(String path) {
        return subscription(path, "enabled");
    }

    /** A subscription of the test tenant to {@code order.created}, delivered to WireMock at {@code path}. */
    protected UUID subscription(String path, String status) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO subscription(id, tenant_id, url, status, event_types, signatures)
                        VALUES (?, ?, ?, ?, '{"order.created"}', ?::jsonb)""",
                id, tenant, "http://localhost:8888" + path, status,
                "[{\"secret\": \"" + SECRET + "\", \"public_key\": null, \"expiration\": null}]");
        return id;
    }

    /** Waits until the subscription has exactly one delivery log, with this status. */
    protected void awaitLog(UUID subscription, String status) {
        Awaitility.await()
                .pollInterval(200, TimeUnit.MILLISECONDS)
                .atMost(60, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(jdbcTemplate.queryForList(
                        "SELECT status FROM delivery WHERE subscription_id = ?", String.class, subscription))
                        .containsExactly(status));
    }

    /**
     * The (single) delivery of the subscription, with its event: {@code event_id} is the {@code webhook-id},
     * {@code input_event_id} the event row holding the payload.
     */
    protected Map<String, Object> logOf(UUID subscription) {
        return jdbcTemplate.queryForMap(DELIVERY_SELECT + " WHERE d.subscription_id = ?", subscription);
    }

    protected static final String DELIVERY_SELECT = """
            SELECT d.id, d.webhook_id AS event_id, d.event_id AS input_event_id, d.subscription_id, d.destination,
                   d.status, d.attempt_count, d.cycle_attempt, d.next_attempt_at, d.last_attempt_at,
                   d.last_http_status, d.error_message, d.signature, d.created_at,
                   e.type AS event_type, e.payload, e.connector
            FROM delivery d JOIN event e ON e.id = d.event_id""";

    /** An order of the tenant, as JSON: what the rules match and transform. */
    protected static String orderJson(String tenant) {
        return """
                {"clientId": "%s", "orderId": 1234, "productName": "Pasta"}""".formatted(tenant);
    }

    /** The order wrapped in a raw {@code order.created} event. */
    protected static String rawOrder(String tenant) {
        return """
                {"type": "order.created", "data": %s}""".formatted(orderJson(tenant));
    }
}
