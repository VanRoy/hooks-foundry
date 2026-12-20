package com.github.vanroy.hooksfoundry.adapters.persistence;

import com.github.vanroy.hooksfoundry.adapters.persistence.converters.SignaturesConverter;
import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.models.SubscriptionStatus;
import com.github.vanroy.hooksfoundry.domain.ports.Slice;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import org.jspecify.annotations.Nullable;
import org.postgresql.util.PGobject;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Repository
public class SubscriptionJdbcRepository implements SubscriptionRepository {

    private static final String COLUMNS = "id, tenant_id, name, url, status, event_types, signatures, created_at, updated_at";

    private final JdbcClient jdbc;
    private final SignaturesConverter signaturesConverter;
    private final RowMapper<Subscription> rowMapper;

    public SubscriptionJdbcRepository(JdbcClient jdbc, SignaturesConverter signaturesConverter) {
        this.jdbc = jdbc;
        this.signaturesConverter = signaturesConverter;
        this.rowMapper = (rs, rowNum) -> Subscription.builder()
                .id(rs.getObject("id", UUID.class))
                .tenantId(rs.getString("tenant_id"))
                .name(rs.getString("name"))
                .url(rs.getString("url"))
                .status(SubscriptionStatus.of(rs.getString("status")))
                .eventTypes(toSet(rs.getArray("event_types")))
                .signatures(signaturesConverter.from((PGobject) rs.getObject("signatures")))
                .createdAt(rs.getTimestamp("created_at").toInstant())
                .updatedAt(rs.getTimestamp("updated_at").toInstant())
                .build();
    }

    @Override
    public Subscription create(Subscription subscription) {
        jdbc.sql("""
                        insert into subscription (id, tenant_id, name, url, status, event_types, signatures)
                        values (:id, :tenantId, :name, :url, :status, :eventTypes, :signatures)""")
                .params(params(subscription))
                .update();
        return findById(subscription.getId()).orElseThrow();
    }

    @Override
    public Collection<Subscription> findEnabledByTenantAndEventType(String tenantId, String eventType) {
        return jdbc.sql("select " + COLUMNS + " from subscription"
                        + " where tenant_id = :tenantId and status = 'enabled' and :eventType = any(event_types)")
                .param("tenantId", tenantId)
                .param("eventType", eventType)
                .query(rowMapper)
                .list();
    }

    @Override
    public Optional<Subscription> findById(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from subscription where id = :id")
                .param("id", id)
                .query(rowMapper)
                .optional();
    }

    @Override
    public Map<UUID, Subscription> findAllById(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("select " + COLUMNS + " from subscription where id in (:ids)")
                .param("ids", ids)
                .query(rowMapper)
                // list(), not stream(): a stream holds its connection until closed
                .list()
                .stream()
                .collect(Collectors.toMap(Subscription::getId, Function.identity()));
    }

    @Override
    public Slice<Subscription> search(Search search, int page, int size) {
        var where = new StringBuilder(" where true");
        Map<String, Object> params = new HashMap<>();
        params.put("limit", size + 1);
        params.put("offset", (long) page * size);
        if (search.tenantId() != null) {
            where.append(" and tenant_id = :tenantId");
            params.put("tenantId", search.tenantId());
        }
        if (search.status() != null) {
            where.append(" and status = :status");
            params.put("status", search.status().name().toLowerCase(Locale.ROOT));
        }
        if (search.text() != null) {
            where.append(" and (name ilike :text or url ilike :text)");
            params.put("text", "%" + escapeLike(search.text()) + "%");
        }
        List<Subscription> rows = jdbc.sql("select " + COLUMNS + " from subscription" + where
                        + " order by created_at desc, id limit :limit offset :offset")
                .params(params)
                .query(rowMapper)
                .list();
        return Slice.of(rows, page, size);
    }

    @Override
    public Subscription update(Subscription subscription) {
        jdbc.sql("""
                        update subscription
                        set tenant_id = :tenantId, name = :name, url = :url, status = :status,
                            event_types = :eventTypes, signatures = :signatures, updated_at = now()
                        where id = :id""")
                .params(params(subscription))
                .update();
        return findById(subscription.getId()).orElseThrow();
    }

    @Override
    public boolean delete(UUID id) {
        return jdbc.sql("delete from subscription where id = :id").param("id", id).update() > 0;
    }

    @Override
    public List<String> findTenants() {
        return jdbc.sql("select distinct tenant_id from subscription where tenant_id is not null order by tenant_id")
                .query(String.class)
                .list();
    }

    @Override
    public Map<SubscriptionStatus, Long> countByStatus() {
        Map<SubscriptionStatus, Long> counts = new EnumMap<>(SubscriptionStatus.class);
        jdbc.sql("select status, count(*) as total from subscription group by status")
                .query(rs -> {
                    counts.put(SubscriptionStatus.of(rs.getString("status")), rs.getLong("total"));
                });
        return counts;
    }

    private Map<String, @Nullable Object> params(Subscription subscription) {
        Map<String, @Nullable Object> params = new HashMap<>();
        params.put("id", subscription.getId());
        params.put("tenantId", subscription.getTenantId());
        params.put("name", subscription.getName());
        params.put("url", subscription.getUrl());
        params.put("status", subscription.getStatus().name().toLowerCase(Locale.ROOT));
        params.put("eventTypes", subscription.getEventTypes().toArray(String[]::new));
        params.put("signatures", signaturesConverter.to(subscription.getSignatures()));
        return params;
    }

    private static Set<String> toSet(@Nullable Array array) throws SQLException {
        if (array == null) {
            return Set.of();
        }
        // Insertion-ordered and tolerant of duplicates, unlike Set.of
        return new LinkedHashSet<>(Arrays.asList((String[]) array.getArray()));
    }

    /** Escape LIKE wildcards so user input is matched literally (PostgreSQL default escape is backslash). */
    static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
