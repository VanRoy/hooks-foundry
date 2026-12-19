package com.github.vanroy.hooksfoundry.endpoints.ui;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.models.Signature;
import com.github.vanroy.hooksfoundry.domain.models.SignatureType;
import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.models.SubscriptionStatus;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.DeliveryDetail;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.DeliveryRow;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.SigningKey;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.SubscriptionDetail;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.SubscriptionRow;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Domain → template models. Dates are rendered in the server time zone.
 */
final class UiMapper {

    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH).withZone(ZONE);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH).withZone(ZONE);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss", Locale.ENGLISH).withZone(ZONE);
    private static final JsonMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    private UiMapper() {
    }

    // ---------- subscriptions ----------

    static SubscriptionRow row(Subscription s) {
        return new SubscriptionRow(
                s.getId().toString(), shortId(s.getId()), displayName(s), s.getTenantId(), s.getUrl(),
                s.getEventTypes().stream().sorted().toList(), signatureLabel(s), key(s.getStatus()), label(s.getStatus()),
                s.getCreatedAt() == null ? "" : DAY.format(s.getCreatedAt()));
    }

    static SubscriptionDetail detail(Subscription s, List<DeliveryRow> recentDeliveries) {
        Instant now = Instant.now();
        List<SigningKey> keys = new ArrayList<>();
        boolean first = true;
        for (Signature signature : s.getSignatures()) {
            Instant expiration = signature.getExpiration();
            String state;
            String tone;
            if (first && signature.isActive(now)) {
                state = "Current";
                tone = "ok";
            } else if (expiration != null && signature.isActive(now)) {
                state = "Grace period · expires in " + humanDuration(Duration.between(now, expiration));
                tone = "warn";
            } else {
                state = "Expired";
                tone = "neutral";
            }
            keys.add(new SigningKey(keyLabel(signature.getType()), state, tone, mask(signature.getVerificationKey())));
            first = false;
        }
        boolean asymmetric = !s.getSignatures().isEmpty() && s.getCurrentSignature().getType() == SignatureType.ASYMMETRIC;
        return new SubscriptionDetail(
                s.getId().toString(), displayName(s), s.getTenantId(), s.getUrl(),
                s.getEventTypes().stream().sorted().toList(), key(s.getStatus()), label(s.getStatus()),
                signatureLabel(s), asymmetric ? s.getEndpointId() : null,
                s.getCreatedAt() == null ? "" : DATE_TIME.format(s.getCreatedAt()),
                s.getUpdatedAt() == null ? "" : DATE_TIME.format(s.getUpdatedAt()),
                keys, recentDeliveries, "/ui/deliveries?subscription=" + s.getId());
    }

    static String displayName(Subscription s) {
        return s.getName() == null || s.getName().isBlank() ? shortId(s.getId()) : s.getName();
    }

    static String signatureLabel(Subscription s) {
        if (s.getSignatures().isEmpty()) {
            return "none";
        }
        return s.getCurrentSignature().getType() == SignatureType.ASYMMETRIC ? "v2a · Ed25519" : "v1 · HMAC";
    }

    static String keyLabel(SignatureType type) {
        return type == SignatureType.ASYMMETRIC ? "v2a · Ed25519" : "v1 · HMAC-SHA256";
    }

    /** {@code whsec_MfKQ…3kQ=} → {@code whsec_••••3kQ=}: enough to tell keys apart, useless to an attacker. */
    static String mask(String key) {
        int prefix = key.indexOf('_') + 1;
        return key.substring(0, prefix) + "••••" + key.substring(Math.max(prefix, key.length() - 4));
    }

    static String key(SubscriptionStatus status) {
        return status.name().toLowerCase(Locale.ROOT);
    }

    static String label(SubscriptionStatus status) {
        return capitalize(status.name());
    }

    // ---------- deliveries ----------

    static DeliveryRow row(EventLog log, Map<UUID, Subscription> subscriptions) {
        Subscription subscription = subscriptions.get(log.getSubscriptionId());
        Instant at = log.getLastAttemptAt() != null ? log.getLastAttemptAt() : log.getCreatedAt();
        Integer http = log.getLastHttpStatus();
        UUID eventId = log.getEventId();
        return new DeliveryRow(
                log.getId().toString(), TIME.format(at), DAY.format(at),
                log.getEventType() == null ? "unknown" : log.getEventType(),
                eventId == null ? "—" : shortId(eventId),
                log.getSubscriptionId().toString(),
                subscription == null ? "deleted · " + shortId(log.getSubscriptionId()) : displayName(subscription),
                subscription == null ? "" : subscription.getTenantId(),
                log.getDestination(), log.getAttemptCount(),
                http == null ? "—" : http.toString(),
                http == null ? "none" : "s" + (http / 100),
                key(log.getStatus()), label(log.getStatus()),
                subscription != null && isReplayable(log));
    }

    static DeliveryDetail detail(EventLog log, Map<UUID, Subscription> subscriptions) {
        String payload = log.getPayload();
        return new DeliveryDetail(
                row(log, subscriptions),
                log.getEventId() == null ? "—" : log.getEventId().toString(),
                DATE_TIME.format(log.getCreatedAt()),
                log.getLastAttemptAt() == null ? "—" : DATE_TIME.format(log.getLastAttemptAt()),
                log.getErrorMessage(),
                payload == null ? null : prettyJson(payload),
                payload == null ? "" : humanBytes(payload.getBytes(StandardCharsets.UTF_8).length),
                log.getSignature(),
                subscriptions.containsKey(log.getSubscriptionId()));
    }

    /** Mirrors the checks of the replay use case, to only offer the action when it can succeed. */
    static boolean isReplayable(EventLog log) {
        return log.getStatus() != EventLogStatus.SUCCESS
                && log.getEventId() != null && log.getEventType() != null && log.getPayload() != null;
    }

    static String key(EventLogStatus status) {
        return status.name().toLowerCase(Locale.ROOT);
    }

    static String label(EventLogStatus status) {
        return capitalize(status.name().replace('_', ' '));
    }

    // ---------- formatting ----------

    static String shortId(UUID id) {
        String value = id.toString();
        return value.substring(0, 4) + "…" + value.substring(value.length() - 4);
    }

    static String humanDuration(Duration duration) {
        if (duration.toDays() >= 1) {
            return duration.toDays() + " d";
        }
        if (duration.toHours() >= 1) {
            return duration.toHours() + " h";
        }
        return Math.max(1, duration.toMinutes()) + " min";
    }

    static String humanBytes(long bytes) {
        return bytes < 1024 ? bytes + " B" : String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
    }

    static String percent(long part, long total) {
        return total == 0 ? "—" : String.format(Locale.ROOT, "%.1f%%", 100.0 * part / total);
    }

    static String number(long value) {
        return String.format(Locale.ENGLISH, "%,d", value);
    }

    private static String prettyJson(String payload) {
        try {
            return JSON.writeValueAsString(JSON.readTree(payload));
        } catch (JacksonException e) {
            return payload; // not JSON: show it as is
        }
    }

    private static String capitalize(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }
}
