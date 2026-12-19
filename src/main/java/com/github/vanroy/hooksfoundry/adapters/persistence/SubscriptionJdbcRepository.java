package com.github.vanroy.hooksfoundry.adapters.persistence;

import com.github.vanroy.hooksfoundry.adapters.persistence.converters.SignaturesConverter;
import com.github.vanroy.hooksfoundry.adapters.persistence.entities.SubscriptionEntity;
import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.models.SubscriptionStatus;
import com.github.vanroy.hooksfoundry.domain.ports.Slice;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import org.jspecify.annotations.Nullable;
import org.postgresql.util.PGobject;
import org.springframework.data.jdbc.core.JdbcAggregateTemplate;
import org.springframework.data.jdbc.repository.query.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Array;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

@Repository
@RequiredArgsConstructor
public class SubscriptionJdbcRepository implements SubscriptionRepository {

    private final JdbcAggregateTemplate aggregateTemplate;
    private final JdbcRepository repository;
    private final SignaturesConverter signaturesConverter;
    private final NamedParameterJdbcTemplate jdbcTemplate;

    private static final String COLUMNS = "id, tenant_id, name, url, status, event_types, signatures, created_at, updated_at";

    private final RowMapper<SubscriptionEntity> rowMapper = (rs, rowNum) -> SubscriptionEntity.builder()
            .id(rs.getObject("id", UUID.class))
            .tenantId(rs.getString("tenant_id"))
            .name(rs.getString("name"))
            .url(rs.getString("url"))
            .status(rs.getString("status"))
            .eventTypes(toSet(rs.getArray("event_types")))
            .signatures((PGobject) rs.getObject("signatures"))
            .createdAt(toInstant(rs.getTimestamp("created_at")))
            .updatedAt(toInstant(rs.getTimestamp("updated_at")))
            .build();

    @Override
    public Subscription create(Subscription subscription) {
        var entity = this.aggregateTemplate.insert(toEntity(subscription));
        return toModel(entity);
    }

    @Override
    public Collection<Subscription> findEnabledByTenantAndEventType(String tenantId, String eventType) {
        // A repository Stream holds its JDBC connection until closed
        try (Stream<SubscriptionEntity> entities = this.repository.findEnabledByTenantAndEventType(tenantId, eventType)) {
            return entities.map(this::toModel).toList();
        }
    }

    @Override
    public Optional<Subscription> findById(UUID id) {
        return this.repository.findById(id).map(this::toModel);
    }

    @Override
    public Map<UUID, Subscription> findAllById(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return StreamSupport.stream(this.repository.findAllById(ids).spliterator(), false)
                .map(this::toModel)
                .collect(Collectors.toMap(Subscription::getId, Function.identity()));
    }

    @Override
    public Slice<Subscription> search(Search search, int page, int size) {
        var where = new StringBuilder(" where true");
        var params = new MapSqlParameterSource()
                .addValue("limit", size + 1)
                .addValue("offset", (long) page * size);
        if (search.tenantId() != null) {
            where.append(" and tenant_id = :tenantId");
            params.addValue("tenantId", search.tenantId());
        }
        if (search.status() != null) {
            where.append(" and status = cast(:status as subscription_status)");
            params.addValue("status", search.status().name().toLowerCase(Locale.ROOT));
        }
        if (search.text() != null) {
            where.append(" and (name ilike :text or url ilike :text)");
            params.addValue("text", "%" + escapeLike(search.text()) + "%");
        }
        List<Subscription> rows = jdbcTemplate.query(
                        "select " + COLUMNS + " from subscription" + where
                                + " order by created_at desc, id limit :limit offset :offset",
                        params, rowMapper)
                .stream()
                .map(this::toModel)
                .toList();
        return Slice.of(rows, page, size);
    }

    @Override
    @Transactional
    public Subscription update(Subscription subscription) {
        this.aggregateTemplate.update(toEntity(subscription));
        // created_at / updated_at are read-only for Spring Data JDBC: refresh the timestamp explicitly
        jdbcTemplate.update("update subscription set updated_at = current_timestamp where id = :id",
                new MapSqlParameterSource("id", subscription.getId()));
        return findById(subscription.getId()).orElseThrow();
    }

    @Override
    public boolean delete(UUID id) {
        return jdbcTemplate.update("delete from subscription where id = :id", new MapSqlParameterSource("id", id)) > 0;
    }

    @Override
    public List<String> findTenants() {
        return jdbcTemplate.queryForList(
                "select distinct tenant_id from subscription where tenant_id is not null order by tenant_id",
                Map.of(), String.class);
    }

    @Override
    public Map<SubscriptionStatus, Long> countByStatus() {
        Map<SubscriptionStatus, Long> counts = new EnumMap<>(SubscriptionStatus.class);
        jdbcTemplate.query("select status::text as status, count(*) as total from subscription group by status",
                rs -> {
                    counts.put(SubscriptionStatus.of(rs.getString("status")), rs.getLong("total"));
                });
        return counts;
    }

    interface JdbcRepository extends CrudRepository<SubscriptionEntity, UUID> {
        @Query(
                """
                        select
                         id, tenant_id, name, url, status, event_types, signatures, created_at, updated_at from subscription 
                        where
                         tenant_id = :tenantId and
                         status = 'enabled' and
                         :eventType = ANY(event_types)
                        """
        )
        Stream<SubscriptionEntity> findEnabledByTenantAndEventType(String tenantId, String eventType);
    }

    @SneakyThrows
    private Subscription toModel(SubscriptionEntity entity) {
        return Subscription.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .name(entity.getName())
                .url(entity.getUrl())
                .status(SubscriptionStatus.of(entity.getStatus()))
                .eventTypes(entity.getEventTypes())
                .signatures(signaturesConverter.from(entity.getSignatures()))
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private SubscriptionEntity toEntity(Subscription model) {
        return SubscriptionEntity.builder()
                .id(model.getId())
                .tenantId(model.getTenantId())
                .name(model.getName())
                .url(model.getUrl())
                .status(model.getStatus().name().toLowerCase(Locale.ROOT))
                .eventTypes(model.getEventTypes())
                .signatures(signaturesConverter.to(model.getSignatures()))
                .build();
    }

    private static Set<String> toSet(@Nullable Array array) throws java.sql.SQLException {
        if (array == null) {
            return Set.of();
        }
        // Insertion-ordered and tolerant of duplicates, unlike Set.of
        return new LinkedHashSet<>(Arrays.asList((String[]) array.getArray()));
    }

    private static @Nullable Instant toInstant(@Nullable Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    /** Escape LIKE wildcards so user input is matched literally (PostgreSQL default escape is backslash). */
    static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
