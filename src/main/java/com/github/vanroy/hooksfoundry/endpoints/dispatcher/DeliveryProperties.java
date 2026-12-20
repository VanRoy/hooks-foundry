package com.github.vanroy.hooksfoundry.endpoints.dispatcher;

import lombok.Data;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Webhook delivery: HTTP client, retry schedule, and the dispatcher of retries and replays.
 * <p>
 * Deliveries are attempted right where the input message is consumed. Failed ones are kept in the
 * delivery log (PostgreSQL), due at their next attempt time, and attempted again by the dispatcher of
 * any instance: retries need nothing from the input transport.
 */
@Data
@ConfigurationProperties("hooks-foundry.delivery")
public class DeliveryProperties {

    Http http = new Http();
    Retry retry = new Retry();
    Dispatcher dispatcher = new Dispatcher();

    @Data
    public static class Http {
        Duration connectTimeout = Duration.ofSeconds(5);
        Duration readTimeout = Duration.ofSeconds(15);
        Destinations destinations = new Destinations();
    }

    /**
     * SSRF protection: which URLs subscriptions may point at. Checked when a subscription is saved
     * and before every attempt.
     */
    @Data
    public static class Destinations {
        /**
         * Allow loopback, private (RFC 1918, IPv6 ULA), link-local (cloud metadata) and other
         * non-public addresses. Off by default; turn on for development or trusted internal receivers.
         */
        boolean allowPrivateNetworks = false;
        /** Host names allowed whatever they resolve to, e.g. an internal receiver ({@code receiver.internal}). */
        List<String> allowedHosts = new ArrayList<>();
        /** Reject {@code http://} URLs. */
        boolean requireHttps = false;
    }

    @Data
    public static class Retry {
        /** Total attempts, the first one included, before the delivery is dead-lettered. */
        int maxAttempts = 30;
        Duration initialInterval = Duration.ofSeconds(10);
        double multiplier = 2.0;
        /** Longest delay between two attempts, {@code Retry-After} included. */
        Duration maxInterval = Duration.ofHours(1);
        /** Per-message random spread applied to each delay, as a fraction of it (0.3 = ±30%). */
        double jitter = 0.3;
    }

    @Data
    public static class Dispatcher {
        /** Wait between two polls of the due deliveries when the last one found less than a batch. */
        Duration pollInterval = Duration.ofSeconds(1);
        /** Due deliveries claimed per poll. */
        int batchSize = 100;
        /** Attempts in flight at once, per instance. */
        int concurrency = 50;
        /**
         * How long a delivery being attempted is reserved: it becomes due again after that if its attempt is never
         * recorded (instance crash). Defaults to the HTTP connect + read timeouts plus 30s.
         */
        @Nullable Duration lease;
    }
}
