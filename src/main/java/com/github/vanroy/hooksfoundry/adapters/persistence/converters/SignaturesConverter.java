package com.github.vanroy.hooksfoundry.adapters.persistence.converters;

import com.github.vanroy.hooksfoundry.domain.models.Signature;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.postgresql.util.PGobject;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.Deque;

@Slf4j
@Component
public class SignaturesConverter {

    // Jackson 3 (java.time built in). A dedicated mapper: the stored format must not follow API settings.
    // Expirations are written as ISO-8601 strings; numeric timestamps written by earlier versions still read.
    private final JsonMapper objectMapper = JsonMapper.builder()
            .disable(DateTimeFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .build();

    private final TypeReference<Deque<Signature>> type = new TypeReference<>() {
    };

    private final ObjectReader reader = this.objectMapper.readerFor(type);
    private final ObjectWriter writer = this.objectMapper.writerFor(type);

    public Deque<Signature> from(@Nullable PGobject source) {
        if (source == null) {
            return new ArrayDeque<>();
        }
        try {
            return reader.readValue(source.getValue());
        } catch (JacksonException e) {
            log.error("Cannot deserialize signatures", e);
            return new ArrayDeque<>();
        }
    }

    public @Nullable PGobject to(Deque<Signature> signatures) {
        try {
            String value = writer.writeValueAsString(signatures);
            var object = new PGobject();
            object.setType("jsonb");
            object.setValue(value);
            return object;
        } catch (JacksonException | SQLException e) {
            log.error("Cannot serialize signatures", e);
            return null;
        }
    }
}
