# Sender-Level Retry + Kafka Listener Concurrency — Applied

## Status: Applied (revised direction)

The original plan (sender-level retry via Spring Retry + Kafka consumer concurrency) was
audited against the Spring Boot 4 / Java 25 stack and revised. **Steps A–C were applied with
corrections; Steps D–F (Spring Retry) were dropped.** Fixing the wiring also surfaced a chain
of pre-existing bugs that had been blocking the integration test suite. All 11 tests now pass.

## Context

Two related gaps:
1. The Kafka listener ran with a single consumer thread — concurrency was never set, so slow
   webhooks blocked the whole topic instead of one partition.
2. `HttpClientEventSender.send()` had no retry logic — a transient HTTP failure meant permanent
   loss of that delivery.

Goal: close the reliability gap **without adding a new dependency**, by wiring the already-written
container-level error handler (exponential backoff + DLQ) and proper consumer concurrency.

---

## What was applied

### Step A — Consumer concurrency (corrected)
`KafkaConfiguration` now calls `container.setConcurrency(properties.getConcurrency())` on each
`ConcurrentMessageListenerContainer`. The original snippet used
`containerSpec.setConcurrency(...)` on a spec type that does not exist; the real API is on the
container instance.

### Step B — Error-handler wiring (corrected)
The existing `WebhookRetryConfiguration.createErrorHandler(...)` is now wired per connector via
`container.setCommonErrorHandler(...)`. The original snippet referenced
`containerSpec.getContainerProperties().setErrorHandler(...)` and an intermediate
`DefaultErrorHandler` wrapper that do not match the real API. The handler now receives the
connector's `KafkaTemplate` as a parameter (see bug fix #3).

### Step C — Dead-code removal
Deleted the dead parameterless `onMessage(ConsumerRecord)` overload from `KafkaTopicListener`;
only the `(ConsumerRecord, Acknowledgment)` variant is invoked by Spring.

### Steps D–F — Dropped (Spring Retry)
Sender-level `@Retryable` was **not** added:
- It would compound with the container's own retry budget (~30 attempts per message before DLQ).
- The plan pinned a pre-2.0 `spring-retry` artifact and cited a Spring Batch type as if it were
  Spring Retry.
- The existing container-level error handler already provides backoff + DLQ, so no new dependency
  is needed.

---

## Bugs fixed (pre-existing, surfaced by the wiring fixes)

`PublishWebhookIT` had never run to completion because the Spring context failed to load. Fixing
the wiring exposed a chain of latent bugs:

1. **Missing `RestClient` bean** — `HttpClientEventSender` injects a `RestClient`, but no bean was
   defined (Spring Boot 4 does not auto-configure one). Created `RestClientConfiguration` with
   `RestClient.builder().build()`.
2. **Missing `@Service` on `ReplayWebhookUseCase`** — `EventLogController` injects it, but the
   class had no stereotype. Added `@Service`.
3. **Missing `KafkaTemplate` bean** — `WebhookRetryConfiguration` field-injected a
   `KafkaTemplate<String,String>`, but `KafkaAutoConfiguration` is excluded in `Application.java`,
   so no such bean existed. `KafkaConfiguration` now registers a per-connector
   `kafkaTemplate-<name>` bean, and the error handler receives the template as a parameter instead
   of via field injection.
4. **`last_attempt_at` / `created_at` NOT NULL violations** — `HttpClientEventSender.createNewLog`
   and `WebhookRetryConfiguration.createOrUpdateEventLog` built `EventLog` without timestamps, and
   the repository INSERTs them explicitly (bypassing the column `DEFAULT NOW()`). Both now set
   `lastAttemptAt` and `createdAt`.
5. **pgjdbc cannot handle `java.time.Instant`** — the PostgreSQL driver cannot infer a SQL type for
   `Instant` (neither as a `setObject` parameter nor via `getObject(col, Instant.class)`).
   `WebhookEventLogJdbcRepository` now converts `Instant` ↔ `java.sql.Timestamp` at the JDBC
   boundary.
6. **Missing `X-HookFoundry-Event` header** — `PublishWebhookIT` expects the webhook POST to carry
   `X-HookFoundry-Event: <eventType>`, but `HttpClientEventSender.send()` never set it. Added
   `.header("X-HookFoundry-Event", event.getType())`.

---

## Version upgrades applied

- Spring Boot 4.0.5 → **4.2.0** (latest GA, 2026-11-19: Spring Framework 7.1, Spring Kafka 4.2 /
  kafka-clients 4.4, Flyway 12.11, json-path 3.0). No code changes were needed: the project uses
  `RestClient` (not the deprecated `RestTemplate`) and builds its own Kafka properties (not the
  deprecated `KafkaProperties.buildProperties*`).
- Event Ruler 1.8.2 → **2.3.0**. The API is unchanged (the 2.0 major was an internal engine swap).
  `rules/orders.yaml` passes 2.2's stricter rule validation.
- GraalVM buildtools 1.0.0 → **1.1.20**
- Error Prone **2.53.0**, NullAway **0.14.4**, assertj-db **3.0.2** (aligned)
- WireMock **3.13.2**, Gradle **9.3.0** (already latest)

## Residual issues fixed

1. **`findById` threw on a missing row.** `queryForObject` raises `EmptyResultDataAccessException`.
   It now uses `query(...).stream().findFirst()`. `updateStatus` / `incrementAttempt` now fail with
   a clear `IllegalStateException` instead of returning `null`.
2. **DLQ path (`WebhookRetryConfiguration`) could not write its event log.**
   - Migration `V20261206000001` makes `event_id`, `signature` and `payload` nullable. A raw
     `ConsumerRecord` has no event id or signature, and a tombstone has no value.
   - The record key is parsed safely. If it isn't a UUID, the event-log write is skipped with a
     warning, but the message is still sent to the DLQ. A null key no longer causes an NPE.
   - The lookup uses `findBySubscriptionId`, matching `HttpClientEventSender`. It previously used
     `findById`, which matches the log's primary key, not the subscription.
   - Replaying a log without a payload returns `NO_PAYLOAD` instead of posting an empty body.
3. **NullAway is now enforced at ERROR** for `com.github.vanroy.hooksfoundry`. Other Error Prone
   checks stay disabled, and generated Spring AOT sources are excluded. Fixes:
   - Nullable fields are annotated with jspecify `@Nullable`: `EventLog`, `Event.signature`, the
     `errorMessage` parameter of `updateStatus`, and `ConnectorsProperties.Kafka`
     `name`/`servers`/`topics`/`topicPattern`. A missing `servers` value now fails fast.
   - `EventLogDTO`, `ReplayWebhookResponseDTO` and `WebhookEventLogEntity` are now records. Their
     no-arg JavaBean constructors could not satisfy NullAway. JSON field names are unchanged.
   - `KafkaTopicListener` accepts a `@Nullable Acknowledgment`, matching Spring Kafka.

## Formerly open items — resolved

- **Unused Redis:** `spring-boot-starter-data-redis` and the Valkey compose service were removed.
- **`spring.jpa.open-in-view`:** removed from `application.yaml` (the project has no JPA).
- **Replay:** `ReplayWebhookUseCase` no longer has `if (true)` or a hard-coded maximum of 10. It re-queues the
  delivery through the regular pipeline and returns 202 (404 / 409 otherwise).
- **Log row reuse:** the delivery log has one row per event and subscription, upserted by event id. Rows are
  no longer shared across a subscription's deliveries.
- **`Event.id` TODO:** the event id is derived from the source record (topic, partition, offset, timestamp),
  the rule and the subscription. It is the same across retries and re-processing.
- **README:** the fictional changelog and version history (including Spring Retry) were replaced with an
  "Unreleased" entry describing the actual behavior.

---

## Verification

`./gradlew build` (compile with NullAway at ERROR, AOT processing, tests) → **12/12 pass**:
`InputEventTest` (9), `SubscriptionRestApiIT`, `PublishWebhookIT`, and the new `DeadLetterIT`.
`DeadLetterIT` publishes an unparseable record and checks two things: a `FAILED` log row with null
`event_id`/`signature` is written, and the record arrives on `webhook-dlq`. The ITs share one
context with a fast retry budget (2 attempts, 100–200 ms backoff), set in `AbstractIntegrationTest`.
