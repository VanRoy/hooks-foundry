package com.github.vanroy.hooksfoundry.adapters.persistence.converters;

import com.github.vanroy.hooksfoundry.domain.models.Signature;
import com.github.vanroy.hooksfoundry.domain.models.SignatureType;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PGobject;

import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

class SignaturesConverterTest {

    private static final String SECRET = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";

    private final SignaturesConverter converter = new SignaturesConverter();

    @Test
    void shouldRoundTripExpirationAsIsoString() {
        Signature expired = Signature.ofSecret(SECRET);
        expired.expire();
        Deque<Signature> signatures = new ArrayDeque<>(List.of(Signature.generate(SignatureType.SYMMETRIC), expired));

        PGobject json = Objects.requireNonNull(converter.to(signatures));

        assertThat(json.getValue()).contains("\"expiration\":\"" + expired.getExpiration() + "\"");
        assertThat(converter.from(json)).containsExactlyElementsOf(signatures);
    }

    @Test
    void shouldReadNumericExpirationWrittenByEarlierVersions() throws SQLException {
        var json = new PGobject();
        json.setType("jsonb");
        json.setValue("[{\"secret\": \"" + SECRET + "\", \"public_key\": null, \"expiration\": 1797500000.000000000}]");

        Deque<Signature> signatures = converter.from(json);

        assertThat(signatures).singleElement()
                .extracting(Signature::getExpiration).isEqualTo(Instant.ofEpochSecond(1797500000L));
    }
}
