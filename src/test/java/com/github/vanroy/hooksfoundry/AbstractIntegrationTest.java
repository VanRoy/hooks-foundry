package com.github.vanroy.hooksfoundry;

import com.github.tomakehurst.wiremock.client.WireMock;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.apache.kafka.common.serialization.StringSerializer;
import org.assertj.core.api.Condition;
import org.assertj.db.api.ChangesAssert;
import org.assertj.db.api.TableAssert;
import org.assertj.db.output.Outputs;
import org.assertj.db.type.AssertDbConnection;
import org.assertj.db.type.AssertDbConnectionFactory;
import org.assertj.db.type.Changes;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;
import org.postgresql.jdbc.PgArray;
import org.postgresql.util.PGobject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.serializer.JacksonJsonSerializer;
import org.springframework.test.web.servlet.client.RestTestClient;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.db.api.Assertions.assertThat;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
// Fast retry budgets so retry / DLQ scenarios finish quickly. Lists bind from a single property
// source, so the whole connector entry is redeclared here. Kept on the shared base class so
// every IT reuses one context: a second context would join the same consumer groups.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "hooks-foundry.connectors.kafka[0].name=main",
        "hooks-foundry.connectors.kafka[0].concurrency=10",
        "hooks-foundry.connectors.kafka[0].servers=localhost:9092",
        "hooks-foundry.connectors.kafka[0].topic-pattern=orders",
        "hooks-foundry.connectors.kafka[0].format=raw",
        // Tests delete and recreate the "orders" topic: refresh metadata quickly so the
        // pattern subscription picks up the new topic (the Kafka default is 5 minutes)
        "hooks-foundry.connectors.kafka[0].properties[metadata.max.age.ms]=1000",
        "hooks-foundry.connectors.kafka[0].ingest-retry.max-attempts=2",
        "hooks-foundry.connectors.kafka[0].ingest-retry.initial-backoff-ms=100",
        "hooks-foundry.connectors.kafka[0].ingest-retry.max-backoff-ms=200",
        "hooks-foundry.connectors.kafka[1].name=cloudevents",
        "hooks-foundry.connectors.kafka[1].servers=localhost:9092",
        "hooks-foundry.connectors.kafka[1].topic-pattern=orders-ce",
        "hooks-foundry.connectors.kafka[1].format=cloudevents",
        "hooks-foundry.connectors.kafka[1].properties[metadata.max.age.ms]=1000",
        "hooks-foundry.delivery.kafka.servers=localhost:9092",
        "hooks-foundry.delivery.kafka.partitions=3",
        "hooks-foundry.delivery.retry.max-attempts=" + AbstractIntegrationTest.DELIVERY_MAX_ATTEMPTS,
        "hooks-foundry.delivery.retry.initial-interval=200ms",
        "hooks-foundry.delivery.retry.multiplier=2.0",
        "hooks-foundry.delivery.retry.max-interval=1s",
        "hooks-foundry.delivery.retry.jitter=0.3",
        "hooks-foundry.delivery.http.read-timeout=2s",
        // WireMock runs on localhost (the blocking itself is covered by NetworkDestinationPolicyTest)
        "hooks-foundry.delivery.http.destinations.allow-private-networks=true",
        // OpenAPI description (OpenApiSpecIT): the REST API only, stable output
        "springdoc.paths-to-match=/tenants/**",
        "springdoc.writer-with-order-by-keys=true"
})
public abstract class AbstractIntegrationTest {

    static final int DELIVERY_MAX_ATTEMPTS = 3;

    @LocalServerPort
    protected int port;

    protected RestTestClient restTestClient;

    @Autowired
    private DataSource dataSource;

    private AssertDbConnection assertDbConnection;
    private KafkaTemplate<String, Object> kafkaTemplate;
    protected WireMock wireMock;

    @BeforeEach
    void setUpRestTestClient() {
        this.restTestClient = RestTestClient.bindToServer()
                .baseUrl("http://localhost:" + port)
                .build();
    }

    @BeforeEach
    void setUpAssertDb() {
        this.assertDbConnection = AssertDbConnectionFactory.of(this.dataSource).create();
    }

    @BeforeEach
    void setupWireMock() {
        this.wireMock = new WireMock("localhost", 8888);
        this.wireMock.resetRequests();
        this.wireMock.resetMappings();
        this.wireMock.resetScenarios();
    }

    @BeforeEach
    void setUpKafkaTemplate() {
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092");
        props.put(ProducerConfig.LINGER_MS_CONFIG, 10);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, JacksonJsonSerializer.class);
        props.put(JacksonJsonSerializer.TYPE_MAPPINGS, "event:com.github.vanroy.hooksfoundry.PublishWebhookIT.Event");

        var producerFactory = new DefaultKafkaProducerFactory<String, Object>(props);

        this.kafkaTemplate = new KafkaTemplate<>(producerFactory);

        Map<String, Object> adminProp = new HashMap<>();
        adminProp.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092");

        try (AdminClient client = AdminClient.create(adminProp)) {
            client.deleteTopics(List.of("orders", "orders-ce"));
            client.createTopics(List.of(new NewTopic("orders", 1, (short) 1), new NewTopic("orders-ce", 1, (short) 1)));
        }
    }

    void publishKafkaMessage(String topic, String key, Object data, Map<String, String> headers) {

        ProducerRecord<String, Object> pr = new ProducerRecord<>(
                topic, null, key, data, headers.entrySet().stream().<Header>map(
                e -> new RecordHeader(e.getKey(), e.getValue().getBytes(StandardCharsets.UTF_8))).toList()
        );
        this.kafkaTemplate.send(pr).join();
    }

    Changes assertDbChanges() {
        return this.assertDbConnection.changes().build().setStartPointNow();
    }

    ChangesAssert assertThatChanges(Changes dbChanges) {
        return assertThat(dbChanges.setEndPointNow());
    }

    TableAssert assertThatTable(String table) {
        return assertThat(this.assertDbConnection.table(table).build());
    }

    void outputTable(String table) {
        Outputs.output(this.assertDbConnection.table(table).build()).toConsole();
    }

    Condition<PGobject> pgObjectMatch(String expectedRegex) {
        return new Condition<>(new PgObjectMatch(expectedRegex), expectedRegex);
    }

    static class PgObjectMatch implements Predicate<PGobject> {
        private final Pattern pattern;

        public PgObjectMatch(String expectedRegex) {
            this.pattern = Pattern.compile(expectedRegex);
        }

        @Override
        public boolean test(PGobject pGobject) {
            return pattern.matcher(pGobject.toString()).matches();
        }
    }

    Condition<PgArray> pgArrayContainsExactly(Object... array) {
        var p = new PgArrayEquals(array);
        return new Condition<>(p, p.toString());
    }

    static class PgArrayEquals implements Predicate<PgArray> {

        private final String expected;

        public PgArrayEquals(Object[] expected) {
            this.expected = "{" + Stream.of(expected).map(Object::toString).collect(Collectors.joining(",")) + "}";
        }

        @Override
        public boolean test(PgArray pgArray) {
            return expected.equals(pgArray.toString());
        }

        @Override
        public String toString() {
            return this.expected;
        }
    }

}
