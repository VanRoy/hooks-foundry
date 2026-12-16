package com.github.vanroy.hooksfoundry.adapters.httpsender;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

import static org.assertj.core.api.Assertions.assertThat;

class HttpClientEventSenderTest {

    @Test
    void parsesRetryAfterSeconds() {
        assertThat(HttpClientEventSender.parseRetryAfter(headers("120"))).isEqualTo(Duration.ofSeconds(120));
    }

    @Test
    void parsesRetryAfterHttpDate() {
        String inOneMinute = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC).plusMinutes(1));
        assertThat(HttpClientEventSender.parseRetryAfter(headers(inOneMinute)))
                .isBetween(Duration.ofSeconds(55), Duration.ofSeconds(60));
    }

    @Test
    void ignoresMissingOrInvalidRetryAfter() {
        assertThat(HttpClientEventSender.parseRetryAfter(new HttpHeaders())).isNull();
        assertThat(HttpClientEventSender.parseRetryAfter(headers("soon"))).isNull();
        assertThat(HttpClientEventSender.parseRetryAfter(headers("-5"))).isNull();
    }

    private static HttpHeaders headers(String retryAfter) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, retryAfter);
        return headers;
    }
}
