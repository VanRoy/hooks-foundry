package com.github.vanroy.hooksfoundry.adapters.persistence;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.DueDelivery;
import com.github.vanroy.hooksfoundry.domain.ports.Slice;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Deliveries ({@code delivery}) and the input events they send ({@code event}, one payload per fan-out).
 * Every time is taken from the database clock, shared by all instances.
 */
@Repository
public class DeliveryJdbcRepository implements WebhookEventLogRepository {

    private static final String SELECT = """
            select d.id, d.webhook_id, d.subscription_id, d.destination, d.status, d.attempt_count,
                   d.next_attempt_at, d.last_attempt_at, d.last_http_status, d.error_message, d.signature,
                   d.created_at, e.type, e.payload, e.connector
            from delivery d
            join event e on e.id = d.event_id""";

    private static final RowMapper<EventLog> ROW_MAPPER = (rs, rowNum) -> EventLog.builder()
            .id(rs.getObject("id", UUID.class))
            .subscriptionId(rs.getObject("subscription_id", UUID.class))
            .eventId(rs.getObject("webhook_id", UUID.class))
            .eventType(rs.getString("type"))
            .destination(rs.getString("destination"))
            .status(EventLogStatus.valueOf(rs.getString("status")))
            .attemptCount(rs.getInt("attempt_count"))
            .nextAttemptAt(toInstant(rs.getTimestamp("next_attempt_at")))
            .lastAttemptAt(toInstant(rs.getTimestamp("last_attempt_at")))
            .lastHttpStatus(rs.getObject("last_http_status", Integer.class))
            .errorMessage(rs.getString("error_message"))
            .payload(rs.getString("payload"))
            .signature(rs.getString("signature"))
            .connector(rs.getString("connector"))
            .createdAt(rs.getTimestamp("created_at").toInstant())
            .build();

    private final JdbcClient jdbc;

    public DeliveryJdbcRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public Set<UUID> createPending(Collection<Delivery> deliveries, Duration dueIn) {
        Set<UUID> events = new HashSet<>();
        Set<UUID> created = new HashSet<>();
        for (Delivery delivery : deliveries) {
            if (events.add(delivery.inputEventId())) {
                jdbc.sql("""
                                insert into event (id, type, connector, payload)
                                values (:id, :type, :connector, :payload)
                                on conflict (id) do nothing""")
                        .param("id", delivery.inputEventId())
                        .param("type", delivery.type())
                        .param("connector", delivery.connector())
                        .param("payload", delivery.payload())
                        .update();
            }
            // The destination is refreshed by each attempt; until then, the subscription's current URL
            jdbc.sql("""
                            insert into delivery (id, webhook_id, event_id, subscription_id, destination, status,
                                                  next_attempt_at)
                            values (:id, :webhookId, :eventId, :subscriptionId,
                                    coalesce((select url from subscription where id = :subscriptionId), ''),
                                    'PENDING', now() + :dueInMillis * interval '1 millisecond')
                            on conflict (webhook_id) do nothing
                            returning webhook_id""")
                    .param("id", UUID.randomUUID())
                    .param("webhookId", delivery.eventId())
                    .param("eventId", delivery.inputEventId())
                    .param("subscriptionId", delivery.subscriptionId())
                    .param("dueInMillis", dueIn.toMillis())
                    .query(UUID.class)
                    .optional()
                    .ifPresent(created::add);
        }
        return created;
    }

    @Override
    public List<DueDelivery> claimDue(int limit, Duration lease) {
        // One statement, so the row locks are held only while the claim is written: concurrent
        // dispatchers skip the rows being claimed, and none is locked while its attempt runs
        return jdbc.sql("""
                        with due as (
                            select id from delivery
                            where status in ('PENDING', 'RETRYING') and next_attempt_at <= now()
                            order by next_attempt_at
                            limit :limit
                            for update skip locked)
                        update delivery d
                        set next_attempt_at = now() + :leaseMillis * interval '1 millisecond'
                        from due, event e
                        where d.id = due.id and e.id = d.event_id
                        returning d.webhook_id, d.event_id, d.subscription_id, d.cycle_attempt,
                                  e.type, e.payload, e.connector""")
                .param("limit", limit)
                .param("leaseMillis", lease.toMillis())
                .query((rs, rowNum) -> new DueDelivery(
                        new Delivery(
                                rs.getObject("webhook_id", UUID.class),
                                rs.getObject("event_id", UUID.class),
                                rs.getObject("subscription_id", UUID.class),
                                rs.getString("type"),
                                rs.getString("payload"),
                                rs.getString("connector")),
                        rs.getInt("cycle_attempt") + 1))
                .list();
    }

    @Override
    public void recordAttempt(Attempt attempt) {
        jdbc.sql("""
                        update delivery
                        set status = :status,
                            destination = coalesce(cast(:destination as varchar), destination),
                            signature = coalesce(cast(:signature as varchar), signature),
                            attempt_count = attempt_count + 1,
                            cycle_attempt = cycle_attempt + 1,
                            last_attempt_at = now(),
                            last_http_status = cast(:httpStatus as integer),
                            error_message = cast(:errorMessage as text),
                            next_attempt_at = now() + cast(:retryInMillis as bigint) * interval '1 millisecond'
                        where webhook_id = :webhookId""")
                .param("status", attempt.status().name())
                .param("destination", attempt.destination())
                .param("signature", attempt.signature())
                .param("httpStatus", attempt.httpStatus())
                .param("errorMessage", attempt.errorMessage())
                // null (no further attempt) yields a null next_attempt_at
                .param("retryInMillis", attempt.retryIn() == null ? null : attempt.retryIn().toMillis())
                .param("webhookId", attempt.eventId())
                .update();
    }

    @Override
    public boolean requeue(UUID id) {
        return jdbc.sql("""
                        update delivery set status = 'PENDING', cycle_attempt = 0, next_attempt_at = now()
                        where id = :id and status <> 'SUCCESS'""")
                .param("id", id)
                .update() > 0;
    }

    @Override
    public Optional<EventLog> findById(UUID id) {
        return jdbc.sql(SELECT + " where d.id = :id").param("id", id).query(ROW_MAPPER).optional();
    }

    @Override
    public Slice<EventLog> search(Search search, int page, int size) {
        var sql = new StringBuilder(SELECT);
        Map<String, Object> params = new HashMap<>();
        params.put("limit", size + 1);
        params.put("offset", (long) page * size);
        if (search.tenantId() != null) {
            sql.append(" join subscription s on s.id = d.subscription_id and s.tenant_id = :tenantId");
            params.put("tenantId", search.tenantId());
        }
        sql.append(" where true");
        if (search.subscriptionId() != null) {
            sql.append(" and d.subscription_id = :subscriptionId");
            params.put("subscriptionId", search.subscriptionId());
        }
        if (!search.statuses().isEmpty()) {
            sql.append(" and d.status in (:statuses)");
            params.put("statuses", search.statuses().stream().map(Enum::name).toList());
        }
        if (search.eventType() != null) {
            sql.append(" and e.type = :eventType");
            params.put("eventType", search.eventType());
        }
        if (search.since() != null) {
            sql.append(" and d.created_at >= :since");
            params.put("since", Timestamp.from(search.since()));
        }
        String text = search.text();
        if (text != null) {
            UUID id = parseUuid(text);
            if (id != null) {
                sql.append(" and (d.webhook_id = :id or d.id = :id)");
                params.put("id", id);
            } else {
                sql.append(" and (d.destination ilike :text or d.error_message ilike :text)");
                params.put("text", "%" + SubscriptionJdbcRepository.escapeLike(text) + "%");
            }
        }
        sql.append(" order by d.created_at desc, d.id limit :limit offset :offset");
        List<EventLog> rows = jdbc.sql(sql.toString()).params(params).query(ROW_MAPPER).list();
        return Slice.of(rows, page, size);
    }

    @Override
    public long countByStatus(EventLogStatus status) {
        return jdbc.sql("select count(*) from delivery where status = :status")
                .param("status", status.name())
                .query(Long.class)
                .single();
    }

    @Override
    public Map<EventLogStatus, Long> countByStatusSince(Instant since) {
        Map<EventLogStatus, Long> counts = new EnumMap<>(EventLogStatus.class);
        jdbc.sql("select status, count(*) as total from delivery where created_at >= :since group by status")
                .param("since", Timestamp.from(since))
                .query(rs -> {
                    counts.put(EventLogStatus.valueOf(rs.getString("status")), rs.getLong("total"));
                });
        return counts;
    }

    @Override
    public List<HourlyCount> countByHourSince(Instant since) {
        return jdbc.sql("""
                        select date_trunc('hour', created_at) as hour, status, count(*) as total
                        from delivery
                        where created_at >= :since
                        group by 1, 2
                        order by 1""")
                .param("since", Timestamp.from(since))
                .query((rs, rowNum) -> new HourlyCount(
                        rs.getTimestamp("hour").toInstant(),
                        EventLogStatus.valueOf(rs.getString("status")),
                        rs.getLong("total")))
                .list();
    }

    private static @Nullable UUID parseUuid(String text) {
        try {
            return UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // pgjdbc cannot read a timestamptz as java.time.Instant: convert at the JDBC boundary
    private static @Nullable Instant toInstant(@Nullable Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
