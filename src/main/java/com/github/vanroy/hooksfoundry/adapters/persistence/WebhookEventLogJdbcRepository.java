package com.github.vanroy.hooksfoundry.adapters.persistence;

import com.github.vanroy.hooksfoundry.adapters.persistence.entities.WebhookEventLogEntity;
import com.github.vanroy.hooksfoundry.adapters.persistence.mapper.WebhookEventLogMapper;
import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.ports.Slice;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class WebhookEventLogJdbcRepository implements WebhookEventLogRepository {

    private final JdbcTemplate jdbcTemplate;
    private final NamedParameterJdbcTemplate namedJdbcTemplate;

    public WebhookEventLogJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.namedJdbcTemplate = new NamedParameterJdbcTemplate(jdbcTemplate);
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
                    rs.getString("connector"),
                    rs.getTimestamp("created_at").toInstant());

    @Override
    public void recordAttempt(EventLog attempt) {
        // One row per event: retries of the same delivery update it in place
        jdbcTemplate.update("""
                        INSERT INTO webhook_event_logs
                            (id, subscription_id, event_id, event_type, destination, status, attempt_count,
                             last_attempt_at, last_http_status, error_message, payload, signature, connector, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (event_id) DO UPDATE SET
                            destination = EXCLUDED.destination,
                            status = EXCLUDED.status,
                            attempt_count = webhook_event_logs.attempt_count + 1,
                            last_attempt_at = EXCLUDED.last_attempt_at,
                            last_http_status = EXCLUDED.last_http_status,
                            error_message = EXCLUDED.error_message,
                            signature = COALESCE(EXCLUDED.signature, webhook_event_logs.signature),
                            connector = COALESCE(EXCLUDED.connector, webhook_event_logs.connector)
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
                attempt.getConnector(),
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
    public Map<UUID, EventLogStatus> findStatusesByEventIds(Collection<UUID> eventIds) {
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, EventLogStatus> statuses = new HashMap<>();
        namedJdbcTemplate.query("SELECT event_id, status FROM webhook_event_logs WHERE event_id IN (:ids)",
                new MapSqlParameterSource("ids", eventIds),
                rs -> {
                    statuses.put(rs.getObject("event_id", UUID.class), EventLogStatus.valueOf(rs.getString("status")));
                });
        return statuses;
    }

    @Override
    public void updateStatusByEventId(UUID eventId, EventLogStatus status, @Nullable String errorMessage) {
        jdbcTemplate.update(
                "UPDATE webhook_event_logs SET status = ?, error_message = COALESCE(?, error_message) WHERE event_id = ?",
                status.name(), errorMessage, eventId);
    }

    @Override
    public Slice<EventLog> search(Search search, int page, int size) {
        var sql = new StringBuilder("SELECT l.* FROM webhook_event_logs l");
        var params = new MapSqlParameterSource()
                .addValue("limit", size + 1)
                .addValue("offset", (long) page * size);
        if (search.tenantId() != null) {
            sql.append(" JOIN subscription s ON s.id = l.subscription_id AND s.tenant_id = :tenantId");
            params.addValue("tenantId", search.tenantId());
        }
        sql.append(" WHERE true");
        if (search.subscriptionId() != null) {
            sql.append(" AND l.subscription_id = :subscriptionId");
            params.addValue("subscriptionId", search.subscriptionId());
        }
        if (!search.statuses().isEmpty()) {
            sql.append(" AND l.status IN (:statuses)");
            params.addValue("statuses", search.statuses().stream().map(Enum::name).toList());
        }
        if (search.eventType() != null) {
            sql.append(" AND l.event_type = :eventType");
            params.addValue("eventType", search.eventType());
        }
        if (search.since() != null) {
            sql.append(" AND l.created_at >= :since");
            params.addValue("since", toTimestamp(search.since()));
        }
        String text = search.text();
        if (text != null) {
            UUID id = parseUuid(text);
            if (id != null) {
                sql.append(" AND (l.event_id = :id OR l.id = :id)");
                params.addValue("id", id);
            } else {
                sql.append(" AND (l.destination ILIKE :text OR l.error_message ILIKE :text)");
                params.addValue("text", "%" + SubscriptionJdbcRepository.escapeLike(text) + "%");
            }
        }
        sql.append(" ORDER BY l.created_at DESC, l.id LIMIT :limit OFFSET :offset");
        List<EventLog> rows = namedJdbcTemplate.query(sql.toString(), params, rowMapper).stream()
                .map(WebhookEventLogMapper::toEventModel)
                .toList();
        return Slice.of(rows, page, size);
    }

    @Override
    public long countByStatus(EventLogStatus status) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM webhook_event_logs WHERE status = ?", Long.class, status.name());
        return count == null ? 0 : count;
    }

    @Override
    public Map<EventLogStatus, Long> countByStatusSince(Instant since) {
        Map<EventLogStatus, Long> counts = new EnumMap<>(EventLogStatus.class);
        jdbcTemplate.query("SELECT status, count(*) AS total FROM webhook_event_logs WHERE created_at >= ? GROUP BY status",
                rs -> {
                    counts.put(EventLogStatus.valueOf(rs.getString("status")), rs.getLong("total"));
                }, toTimestamp(since));
        return counts;
    }

    @Override
    public List<HourlyCount> countByHourSince(Instant since) {
        return jdbcTemplate.query("""
                        SELECT date_trunc('hour', created_at) AS hour, status, count(*) AS total
                        FROM webhook_event_logs
                        WHERE created_at >= ?
                        GROUP BY 1, 2
                        ORDER BY 1""",
                (rs, rowNum) -> new HourlyCount(
                        rs.getTimestamp("hour").toInstant(),
                        EventLogStatus.valueOf(rs.getString("status")),
                        rs.getLong("total")),
                toTimestamp(since));
    }

    private static @Nullable UUID parseUuid(String text) {
        try {
            return UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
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
