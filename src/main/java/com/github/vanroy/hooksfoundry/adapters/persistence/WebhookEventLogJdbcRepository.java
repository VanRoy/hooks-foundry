package com.github.vanroy.hooksfoundry.adapters.persistence;

import com.github.vanroy.hooksfoundry.adapters.persistence.entities.WebhookEventLogEntity;
import com.github.vanroy.hooksfoundry.adapters.persistence.mapper.WebhookEventLogMapper;
import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class WebhookEventLogJdbcRepository implements WebhookEventLogRepository {

    private final JdbcTemplate jdbcTemplate;

    public WebhookEventLogJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private final RowMapper<WebhookEventLogEntity> rowMapper = (ResultSet rs, int rowNum) ->
            new WebhookEventLogEntity(
                    rs.getObject("id", UUID.class),
                    rs.getObject("subscription_id", UUID.class),
                    rs.getObject("event_id", UUID.class),
                    rs.getString("event_type"),
                    rs.getString("destination"),
                    rs.getString("status"),
                    rs.getInt("attempt_count"),
                    toInstant(rs.getTimestamp("last_attempt_at")),
                    rs.getObject("last_http_status", Integer.class),
                    rs.getString("error_message"),
                    rs.getString("payload"),
                    rs.getString("signature"),
                    rs.getTimestamp("created_at").toInstant());

    @Override
    public void recordAttempt(EventLog attempt) {
        // One row per event: retries of the same delivery update it in place
        jdbcTemplate.update("""
                        INSERT INTO webhook_event_logs
                            (id, subscription_id, event_id, event_type, destination, status, attempt_count,
                             last_attempt_at, last_http_status, error_message, payload, signature, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (event_id) DO UPDATE SET
                            destination = EXCLUDED.destination,
                            status = EXCLUDED.status,
                            attempt_count = webhook_event_logs.attempt_count + 1,
                            last_attempt_at = EXCLUDED.last_attempt_at,
                            last_http_status = EXCLUDED.last_http_status,
                            error_message = EXCLUDED.error_message,
                            signature = COALESCE(EXCLUDED.signature, webhook_event_logs.signature)
                        """,
                attempt.getId(),
                attempt.getSubscriptionId(),
                attempt.getEventId(),
                attempt.getEventType(),
                attempt.getDestination(),
                attempt.getStatus().name(),
                attempt.getAttemptCount(),
                toTimestamp(attempt.getLastAttemptAt()),
                attempt.getLastHttpStatus(),
                attempt.getErrorMessage(),
                attempt.getPayload(),
                attempt.getSignature(),
                toTimestamp(attempt.getCreatedAt()));
    }

    @Override
    public List<EventLog> findBySubscriptionId(UUID subscriptionId) {
        return jdbcTemplate.query(
                        "SELECT * FROM webhook_event_logs WHERE subscription_id = ? ORDER BY created_at DESC",
                        rowMapper, subscriptionId)
                .stream()
                .map(WebhookEventLogMapper::toEventModel)
                .toList();
    }

    @Override
    public Optional<EventLog> findById(UUID id) {
        // query() returns an empty list for a missing row; queryForObject would throw
        return jdbcTemplate.query("SELECT * FROM webhook_event_logs WHERE id = ?", rowMapper, id)
                .stream()
                .findFirst()
                .map(WebhookEventLogMapper::toEventModel);
    }

    @Override
    public void updateStatusByEventId(UUID eventId, EventLogStatus status, @Nullable String errorMessage) {
        jdbcTemplate.update(
                "UPDATE webhook_event_logs SET status = ?, error_message = COALESCE(?, error_message) WHERE event_id = ?",
                status.name(), errorMessage, eventId);
    }

    // pgjdbc cannot infer a SQL type for java.time.Instant (neither as a parameter
    // nor via getObject(col, Instant.class)); convert at the JDBC boundary instead.
    private static @Nullable Timestamp toTimestamp(@Nullable Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static @Nullable Instant toInstant(@Nullable Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
