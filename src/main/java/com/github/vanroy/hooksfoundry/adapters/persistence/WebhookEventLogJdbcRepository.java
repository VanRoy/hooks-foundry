package com.github.vanroy.hooksfoundry.adapters.persistence;

import com.github.vanroy.hooksfoundry.adapters.persistence.entities.WebhookEventLogEntity;
import com.github.vanroy.hooksfoundry.adapters.persistence.mapper.WebhookEventLogMapper;
import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class WebhookEventLogJdbcRepository implements WebhookEventLogRepository {

    private final JdbcTemplate jdbcTemplate;

    public WebhookEventLogJdbcRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private final RowMapper<WebhookEventLogEntity> rowMapper = (ResultSet rs, int rowNum) -> {
        WebhookEventLogEntity entity = new WebhookEventLogEntity();
        entity.setId(rs.getObject("id", UUID.class));
        entity.setSubscriptionId(rs.getObject("subscription_id", UUID.class));
        entity.setEventId(rs.getObject("event_id", UUID.class));
        entity.setDestination(rs.getString("destination"));
        entity.setStatus(rs.getString("status"));
        entity.setAttemptCount(rs.getInt("attempt_count"));
        entity.setLastAttemptAt(rs.getObject("last_attempt_at", Instant.class));
        entity.setErrorMessage(rs.getString("error_message"));
        entity.setPayload(rs.getString("payload"));
        entity.setSignature(rs.getString("signature"));
        entity.setCreatedAt(rs.getObject("created_at", Instant.class));
        return entity;
    };

    @Override
    public EventLog create(EventLog eventLog) {
        int rows = jdbcTemplate.update(
                "INSERT INTO webhook_event_logs " +
                        "(id, subscription_id, event_id, destination, status, attempt_count, " +
                        "last_attempt_at, error_message, payload, signature, created_at) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                eventLog.getId(),
                eventLog.getSubscriptionId(),
                eventLog.getEventId(),
                eventLog.getDestination(),
                eventLog.getStatus().name(),
                eventLog.getAttemptCount(),
                eventLog.getLastAttemptAt(),
                eventLog.getErrorMessage(),
                eventLog.getPayload(),
                eventLog.getSignature(),
                eventLog.getCreatedAt());
        return eventLog;
    }

    @Override
    public List<EventLog> findBySubscriptionId(UUID subscriptionId) {
        List<WebhookEventLogEntity> results = jdbcTemplate.query(
                "SELECT * FROM webhook_event_logs WHERE subscription_id = ?",
                rowMapper, subscriptionId);
        List<EventLog> eventLogs = new ArrayList<>();
        for (WebhookEventLogEntity entity : results) {
            eventLogs.add(WebhookEventLogMapper.toEventModel(entity));
        }
        return eventLogs;
    }

    @Override
    public List<EventLog> findByStatus(EventLogStatus status) {
        List<WebhookEventLogEntity> results = jdbcTemplate.query(
                "SELECT * FROM webhook_event_logs WHERE status = ?",
                rowMapper, status.name());
        List<EventLog> eventLogs = new ArrayList<>();
        for (WebhookEventLogEntity entity : results) {
            eventLogs.add(WebhookEventLogMapper.toEventModel(entity));
        }
        return eventLogs;
    }

    @Override
    public Optional<EventLog> findById(UUID id) {
        return Optional.ofNullable(
                jdbcTemplate.queryForObject(
                        "SELECT * FROM webhook_event_logs WHERE id = ?",
                        rowMapper, id))
                .map(WebhookEventLogMapper::toEventModel);
    }

    @Override
    public EventLog updateStatus(UUID id, EventLogStatus status, String errorMessage) {
        jdbcTemplate.update(
                "UPDATE webhook_event_logs SET status = ?, error_message = ?, last_attempt_at = NOW() WHERE id = ?",
                status.name(), errorMessage, id);
        return findById(id).orElse(null);
    }

    @Override
    public EventLog incrementAttempt(UUID id) {
        jdbcTemplate.update(
                "UPDATE webhook_event_logs SET attempt_count = attempt_count + 1, last_attempt_at = NOW() WHERE id = ?",
                id);
        return findById(id).orElse(null);
    }
}
