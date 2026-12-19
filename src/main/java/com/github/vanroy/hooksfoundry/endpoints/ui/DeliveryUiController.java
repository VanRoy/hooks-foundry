package com.github.vanroy.hooksfoundry.endpoints.ui;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.ports.Slice;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository.HourlyCount;
import com.github.vanroy.hooksfoundry.domain.usecases.ReplayWebhookUseCase;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.Bar;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.DeliveryList;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.Notice;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.Option;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Admin console: delivery log, with filters, live refresh and replay.
 */
@Controller
@RequiredArgsConstructor
@RequestMapping("/ui/deliveries")
class DeliveryUiController {

    /** Status filter values: one status, or the "problems" shortcut. */
    private static final String PROBLEMS = "PROBLEMS";
    private static final Map<String, Duration> RANGES = rangeMap();
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:00", Locale.ENGLISH)
            .withZone(ZoneId.systemDefault());

    private final WebhookEventLogRepository eventLogRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final ReplayWebhookUseCase replayUseCase;

    @GetMapping
    String list(@RequestParam(required = false) @Nullable String tenant,
                @RequestParam(required = false) @Nullable UUID subscription,
                @RequestParam(required = false) @Nullable String status,
                @RequestParam(name = "event_type", required = false) @Nullable String eventType,
                @RequestParam(required = false) @Nullable String q,
                @RequestParam(defaultValue = "24h") String range,
                @RequestParam(defaultValue = "0") int page,
                Model model) {
        String tenantId = UiSupport.blankToNull(tenant);
        String type = UiSupport.blankToNull(eventType);
        String text = UiSupport.blankToNull(q);
        Duration window = RANGES.get(range);
        Slice<EventLog> slice = eventLogRepository.search(new WebhookEventLogRepository.Search(
                        tenantId, subscription, statuses(status), type, text,
                        window == null || window.isZero() ? null : Instant.now().minus(window)),
                Math.max(0, page), UiSupport.PAGE_SIZE);
        Map<UUID, Subscription> subscriptions = subscriptions(slice.items(), subscription);
        Subscription filteredSubscription = subscription == null ? null : subscriptions.get(subscription);

        Instant since = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(Duration.ofHours(23));
        Map<EventLogStatus, Long> last24h = eventLogRepository.countByStatusSince(since);

        model.addAttribute("list", new DeliveryList(
                slice.items().stream().map(log -> UiMapper.row(log, subscriptions)).toList(),
                bars(eventLogRepository.countByHourSince(since), since),
                last24h.getOrDefault(EventLogStatus.SUCCESS, 0L),
                last24h.getOrDefault(EventLogStatus.RETRYING, 0L) + last24h.getOrDefault(EventLogStatus.PENDING, 0L),
                last24h.getOrDefault(EventLogStatus.FAILED, 0L) + last24h.getOrDefault(EventLogStatus.DEAD_LETTER, 0L),
                Stream.concat(Stream.of(new Option("", "All tenants", tenantId == null)),
                        subscriptionRepository.findTenants().stream().map(t -> new Option(t, t, t.equals(tenantId)))).toList(),
                statusOptions(status),
                RANGES.keySet().stream().map(r -> new Option(r, rangeLabel(r), r.equals(range))).toList(),
                UiSupport.nullToEmpty(type),
                UiSupport.nullToEmpty(text),
                subscription == null ? null : subscription.toString(),
                subscription == null ? null : filteredSubscription != null
                        ? UiMapper.displayName(filteredSubscription) : UiMapper.shortId(subscription),
                UiSupport.currentUrl(),
                UiSupport.pager(slice)));
        return "deliveries/list";
    }

    @GetMapping("/{id}")
    String detail(@PathVariable UUID id, Model model) {
        return renderDetail(id, null, model);
    }

    @PostMapping("/{id}/replay")
    String replay(@PathVariable UUID id, Model model, HttpServletResponse response) {
        EventLog log = eventLogRepository.findById(id).orElseThrow(() -> UiSupport.notFound("Delivery"));
        var result = replayUseCase.replayWebhook(log.getSubscriptionId(), id);
        Notice notice = switch (result.status()) {
            case "QUEUED" -> Notice.ok("Delivery queued for replay: refresh to follow its progress");
            case "ALREADY_SUCCESSFUL" -> Notice.warn("Delivery already succeeded: nothing to replay");
            case "NOT_REPLAYABLE" -> Notice.warn("Delivery cannot be replayed: recorded by an older version, or its connector is no longer configured");
            default -> Notice.warn("Delivery not found");
        };
        UiSupport.pushUrl(response, "/ui/deliveries/" + id);
        return renderDetail(id, notice, model);
    }

    private String renderDetail(UUID id, @Nullable Notice notice, Model model) {
        EventLog log = eventLogRepository.findById(id).orElseThrow(() -> UiSupport.notFound("Delivery"));
        model.addAttribute("delivery", UiMapper.detail(log, subscriptionRepository.findAllById(Set.of(log.getSubscriptionId()))));
        if (notice != null) {
            model.addAttribute("notice", notice);
        }
        return "deliveries/detail";
    }

    private Map<UUID, Subscription> subscriptions(List<EventLog> logs, @Nullable UUID filtered) {
        Set<UUID> ids = new HashSet<>();
        logs.forEach(log -> ids.add(log.getSubscriptionId()));
        if (filtered != null) {
            ids.add(filtered);
        }
        return new HashMap<>(subscriptionRepository.findAllById(ids));
    }

    private static Set<EventLogStatus> statuses(@Nullable String status) {
        if (status == null || status.isBlank()) {
            return Set.of();
        }
        if (PROBLEMS.equals(status)) {
            return EnumSet.of(EventLogStatus.FAILED, EventLogStatus.DEAD_LETTER);
        }
        try {
            return EnumSet.of(EventLogStatus.valueOf(status));
        } catch (IllegalArgumentException e) {
            return Set.of();
        }
    }

    private static List<Option> statusOptions(@Nullable String selected) {
        String value = selected == null ? "" : selected;
        List<Option> options = new ArrayList<>();
        options.add(new Option("", "Any status", value.isEmpty()));
        options.add(new Option(PROBLEMS, "Failed + dead letters", PROBLEMS.equals(value)));
        for (EventLogStatus s : EventLogStatus.values()) {
            options.add(new Option(s.name(), UiMapper.label(s), s.name().equals(value)));
        }
        return options;
    }

    /** 24 hourly bars, empty hours included, heights relative to the busiest hour. */
    private static List<Bar> bars(List<HourlyCount> counts, Instant since) {
        Map<Instant, Map<EventLogStatus, Long>> byHour = counts.stream().collect(Collectors.groupingBy(
                HourlyCount::hour, Collectors.toMap(HourlyCount::status, HourlyCount::count, Long::sum,
                        () -> new EnumMap<>(EventLogStatus.class))));
        List<Map<EventLogStatus, Long>> hours = new ArrayList<>();
        List<Instant> starts = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            Instant hour = since.plus(Duration.ofHours(i));
            starts.add(hour);
            hours.add(byHour.getOrDefault(hour, Map.of()));
        }
        long max = Math.max(1, hours.stream()
                .mapToLong(h -> h.values().stream().mapToLong(Long::longValue).sum()).max().orElse(1));
        List<Bar> bars = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            Map<EventLogStatus, Long> h = hours.get(i);
            long ok = h.getOrDefault(EventLogStatus.SUCCESS, 0L) + h.getOrDefault(EventLogStatus.DISCARDED, 0L);
            long warn = h.getOrDefault(EventLogStatus.RETRYING, 0L) + h.getOrDefault(EventLogStatus.PENDING, 0L);
            long err = h.getOrDefault(EventLogStatus.FAILED, 0L) + h.getOrDefault(EventLogStatus.DEAD_LETTER, 0L);
            bars.add(new Bar(HOUR.format(starts.get(i)) + " · " + (ok + warn + err) + " deliveries",
                    height(ok, max), height(warn, max), height(err, max)));
        }
        return bars;
    }

    /** Non-empty series get at least a visible sliver. */
    private static int height(long value, long max) {
        return value == 0 ? 0 : (int) Math.max(3, Math.round(100.0 * value / max));
    }

    private static Map<String, Duration> rangeMap() {
        Map<String, Duration> ranges = new java.util.LinkedHashMap<>();
        ranges.put("1h", Duration.ofHours(1));
        ranges.put("24h", Duration.ofDays(1));
        ranges.put("7d", Duration.ofDays(7));
        ranges.put("30d", Duration.ofDays(30));
        ranges.put("all", Duration.ZERO); // no lower bound
        return ranges;
    }

    private static String rangeLabel(String range) {
        return switch (range) {
            case "1h" -> "Last hour";
            case "24h" -> "Last 24 hours";
            case "7d" -> "Last 7 days";
            case "30d" -> "Last 30 days";
            default -> "All time";
        };
    }
}
