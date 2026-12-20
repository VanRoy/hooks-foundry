package com.github.vanroy.hooksfoundry.endpoints.ui.views;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Template models of the admin console: pre-formatted, so templates hold no domain logic.
 */
public interface Views {

    /** Sidebar counters, present on every page. */
    record Nav(long subscriptions, long deadLetters) {
    }

    /** A one-off message shown as a toast after an action. {@code tone} is ok, warn or err. */
    record Notice(String tone, String message) {
        public static Notice ok(String message) {
            return new Notice("ok", message);
        }

        public static Notice warn(String message) {
            return new Notice("warn", message);
        }
    }

    record Option(String value, String label, boolean selected) {
    }

    record Pager(String summary, @Nullable String previousUrl, @Nullable String nextUrl) {
    }

    record Kpi(String label, String value, @Nullable String hint, String tone) {
    }

    // ---------- subscriptions ----------

    record SubscriptionRow(String id, String shortId, String name, String tenantId, String url,
                           List<String> eventTypes, String signature, String status, String statusLabel,
                           String created) {
    }

    record SubscriptionList(List<SubscriptionRow> rows, List<Kpi> kpis, List<Option> tenants,
                            List<Option> statuses, String text, boolean filtered, Pager pager) {
    }

    /**
     * @param tone ok (current), warn (grace period) or neutral (expired)
     */
    record SigningKey(String label, String state, String tone, String maskedKey) {
    }

    record SubscriptionDetail(String id, String name, String tenantId, String url, List<String> eventTypes,
                              String status, String statusLabel, String signature, @Nullable String endpointId,
                              String created, String updated, List<SigningKey> keys,
                              List<DeliveryRow> recentDeliveries, String deliveriesUrl) {
    }

    /** A signing key shown once, right after it was generated. */
    record RevealedKey(String title, String subtitle, String kind, String key, @Nullable String endpointId) {
    }

    /**
     * Create / edit form, bound from the request. Field errors are keyed by field name.
     */
    record SubscriptionFormView(@Nullable String id, String tenantId, String name, String url, String eventTypes,
                                String signatureType, String secret, Map<String, String> errors) {
        public boolean editing() {
            return id != null;
        }

        public @Nullable String error(String field) {
            return errors.get(field);
        }
    }

    // ---------- deliveries ----------

    record DeliveryRow(String id, String time, String date, String eventType, String shortEventId,
                       String subscriptionId, String subscriptionName, String tenantId, String destination,
                       int attempts, String http, String httpTone, String status, String statusLabel,
                       boolean replayable) {
    }

    /** One hourly bar of the volume chart; heights are percentages of the busiest hour. */
    record Bar(String label, int okHeight, int warnHeight, int errHeight) {
    }

    record DeliveryList(List<DeliveryRow> rows, List<Bar> bars, long ok24h, long retrying24h, long failed24h,
                        List<Option> tenants, List<Option> statuses, List<Option> ranges, String eventType,
                        String text, @Nullable String subscriptionId, @Nullable String subscriptionName,
                        String currentUrl, Pager pager) {
    }

    record DeliveryDetail(DeliveryRow row, String eventId, String firstSeen, String lastAttempt,
                          @Nullable String nextAttempt, @Nullable String error, String payload, String payloadSize,
                          @Nullable String signature, boolean subscriptionExists) {
    }
}
