package com.github.vanroy.hooksfoundry.adapters.httpsender;

import com.github.vanroy.hooksfoundry.domain.exceptions.InvalidDestinationException;
import com.github.vanroy.hooksfoundry.domain.exceptions.NonRetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.exceptions.RetryableDeliveryException;
import com.github.vanroy.hooksfoundry.domain.models.Event;
import com.github.vanroy.hooksfoundry.domain.ports.DestinationPolicy;
import com.github.vanroy.hooksfoundry.domain.ports.EventSender;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * Sends webhooks with the Standard Webhooks headers and classifies failures:
 * transient ones (no response, timeout, 5xx, 408, 425, 429) are retryable, anything else
 * that is not a 2xx (other 4xx, redirects, invalid or blocked URL) is permanent.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HttpClientEventSender implements EventSender {

    static final String HEADER_ID = "webhook-id";
    static final String HEADER_TIMESTAMP = "webhook-timestamp";
    static final String HEADER_SIGNATURE = "webhook-signature";
    static final String HEADER_EVENT_TYPE = "X-HookFoundry-Event";

    private final RestClient restClient;
    private final DestinationPolicy destinationPolicy;

    @Override
    public int send(Event event) {
        try {
            // Checked on every attempt: the host may resolve to another address since the subscription was saved
            destinationPolicy.check(event.getDestination());
        } catch (InvalidDestinationException e) {
            throw new NonRetryableDeliveryException(String.valueOf(e.getMessage()), null, e);
        }
        HttpStatusCode status;
        Duration retryAfter;
        try {
            var response = restClient.post()
                    .uri(event.getDestination())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HEADER_ID, event.getId().toString())
                    .header(HEADER_TIMESTAMP, String.valueOf(event.getTimestamp().getEpochSecond()))
                    .header(HEADER_SIGNATURE, event.getSignature())
                    .header(HEADER_EVENT_TYPE, event.getType())
                    .body(event.getPayload())
                    // Read status and headers only; the body is ignored and the response closed
                    .exchange((request, res) -> new Response(res.getStatusCode(), parseRetryAfter(res.getHeaders())));
            status = response.status();
            retryAfter = response.retryAfter();
        } catch (IllegalArgumentException e) {
            throw new NonRetryableDeliveryException("Invalid destination: " + e.getMessage(), null, e);
        } catch (RestClientException e) {
            // No response: connection refused, DNS failure, timeout, ...
            throw new RetryableDeliveryException("No response: " + e.getMessage(), null, null, e);
        }

        int code = status.value();
        if (status.is2xxSuccessful()) {
            log.debug("Webhook {} delivered to {} ({})", event.getId(), event.getDestination(), code);
            return code;
        }
        String message = "HTTP " + code + " from " + event.getDestination();
        if (status.is5xxServerError() || code == 408 || code == 425 || code == 429) {
            throw new RetryableDeliveryException(message, code, retryAfter, null);
        }
        if (status.is3xxRedirection()) {
            message += " (redirects are not followed)";
        }
        throw new NonRetryableDeliveryException(message, code, null);
    }

    /** {@code Retry-After} is either a number of seconds or an HTTP date. */
    static @Nullable Duration parseRetryAfter(HttpHeaders headers) {
        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null || value.isBlank()) {
            return null;
        }
        value = value.trim();
        try {
            long seconds = Long.parseLong(value);
            return seconds >= 0 ? Duration.ofSeconds(seconds) : null;
        } catch (NumberFormatException ignored) {
            // not delta-seconds, try the HTTP date form
        }
        try {
            Instant at = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            Duration delay = Duration.between(Instant.now(), at);
            return delay.isNegative() ? Duration.ZERO : delay;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private record Response(HttpStatusCode status, @Nullable Duration retryAfter) {
    }
}
