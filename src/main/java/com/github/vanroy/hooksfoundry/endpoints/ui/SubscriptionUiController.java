package com.github.vanroy.hooksfoundry.endpoints.ui;

import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;
import com.github.vanroy.hooksfoundry.domain.exceptions.InvalidDestinationException;
import com.github.vanroy.hooksfoundry.domain.exceptions.InvalidSigningKeyException;
import com.github.vanroy.hooksfoundry.domain.models.SignatureType;
import com.github.vanroy.hooksfoundry.domain.models.Subscription;
import com.github.vanroy.hooksfoundry.domain.models.SubscriptionStatus;
import com.github.vanroy.hooksfoundry.domain.ports.Slice;
import com.github.vanroy.hooksfoundry.domain.ports.SubscriptionRepository;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import com.github.vanroy.hooksfoundry.domain.usecases.ChangeSubscriptionStatusUseCase;
import com.github.vanroy.hooksfoundry.domain.usecases.CreateSubscriptionUseCase;
import com.github.vanroy.hooksfoundry.domain.usecases.DeleteSubscriptionUseCase;
import com.github.vanroy.hooksfoundry.domain.usecases.RotateSigningKeyUseCase;
import com.github.vanroy.hooksfoundry.domain.usecases.UpdateSubscriptionUseCase;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.Kpi;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.Notice;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.Option;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.RevealedKey;
import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.SubscriptionList;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Admin console: subscriptions. Pages are full HTML documents; htmx ({@code hx-boost}) swaps the body.
 */
@Controller
@RequiredArgsConstructor
@RequestMapping("/ui/subscriptions")
class SubscriptionUiController {

    private static final int RECENT_DELIVERIES = 8;

    private final SubscriptionRepository subscriptionRepository;
    private final WebhookEventLogRepository eventLogRepository;
    private final CreateSubscriptionUseCase createUseCase;
    private final UpdateSubscriptionUseCase updateUseCase;
    private final ChangeSubscriptionStatusUseCase statusUseCase;
    private final RotateSigningKeyUseCase rotateUseCase;
    private final DeleteSubscriptionUseCase deleteUseCase;

    @GetMapping
    String list(@RequestParam(required = false) @Nullable String tenant,
                @RequestParam(required = false) @Nullable SubscriptionStatus status,
                @RequestParam(required = false) @Nullable String q,
                @RequestParam(required = false) @Nullable String deleted,
                @RequestParam(defaultValue = "0") int page,
                Model model) {
        String tenantId = UiSupport.blankToNull(tenant);
        String text = UiSupport.blankToNull(q);
        Slice<Subscription> slice = subscriptionRepository.search(
                new SubscriptionRepository.Search(tenantId, status, text), Math.max(0, page), UiSupport.PAGE_SIZE);

        model.addAttribute("list", new SubscriptionList(
                slice.items().stream().map(UiMapper::row).toList(),
                kpis(),
                tenantOptions(tenantId),
                Stream.concat(Stream.of(new Option("", "Any status", status == null)),
                        Arrays.stream(SubscriptionStatus.values())
                                .map(s -> new Option(s.name(), UiMapper.label(s), s == status))).toList(),
                UiSupport.nullToEmpty(text),
                tenantId != null || status != null || text != null,
                UiSupport.pager(slice)));
        if (deleted != null) {
            model.addAttribute("notice", Notice.ok("Subscription " + deleted + " deleted"));
        }
        return "subscriptions/list";
    }

    @GetMapping("/new")
    String newForm(Model model) {
        model.addAttribute("form", SubscriptionForm.empty().view(null, Map.of()));
        return "subscriptions/form";
    }

    @PostMapping
    String create(@Valid @ModelAttribute("subscriptionForm") SubscriptionForm form, BindingResult result,
                  Model model, HttpServletResponse response) {
        if (form.asymmetric() && UiSupport.blankToNull(form.secret()) != null) {
            result.rejectValue("secret", "asymmetric", "cannot be provided for asymmetric signatures");
        }
        if (result.hasErrors()) {
            model.addAttribute("form", form.view(null, result));
            return "subscriptions/form";
        }
        CreateSubscriptionUseCase.Response created;
        try {
            created = createUseCase.execute(CreateSubscriptionUseCase.Request.builder()
                    .tenantId(String.valueOf(form.tenantId()).strip())
                    .name(String.valueOf(form.name()).strip())
                    .url(String.valueOf(form.url()).strip())
                    .eventTypes(form.eventTypeSet())
                    .signatureType(form.asymmetric() ? SignatureType.ASYMMETRIC : SignatureType.SYMMETRIC)
                    .secret(UiSupport.blankToNull(form.secret()))
                    .build());
        } catch (InvalidSigningKeyException e) {
            model.addAttribute("form", form.view(null, Map.of("secret", String.valueOf(e.getMessage()))));
            return "subscriptions/form";
        } catch (InvalidDestinationException e) {
            model.addAttribute("form", form.view(null, Map.of("url", String.valueOf(e.getMessage()))));
            return "subscriptions/form";
        }
        model.addAttribute("revealed", revealed("Subscription created", created.signatureType(),
                created.verificationKey(), created.endpointId(), form));
        return renderDetail(created.id(), null, model, response);
    }

    @GetMapping("/{id}")
    String detail(@PathVariable UUID id, Model model) {
        return renderDetail(id, null, model, null);
    }

    @GetMapping("/{id}/edit")
    String editForm(@PathVariable UUID id, Model model) {
        Subscription s = subscriptionRepository.findById(id).orElseThrow(() -> UiSupport.notFound("Subscription"));
        var form = new SubscriptionForm(s.getTenantId(), s.getName(), s.getUrl(),
                String.join(", ", s.getEventTypes().stream().sorted().toList()), null, null);
        model.addAttribute("form", form.view(id.toString(), Map.of()));
        return "subscriptions/form";
    }

    @PostMapping("/{id}")
    String update(@PathVariable UUID id, @Valid @ModelAttribute("subscriptionForm") SubscriptionForm form,
                  BindingResult result, Model model, HttpServletResponse response) {
        if (result.hasErrors()) {
            model.addAttribute("form", form.view(id.toString(), result));
            return "subscriptions/form";
        }
        try {
            updateUseCase.execute(id, String.valueOf(form.name()).strip(), String.valueOf(form.url()).strip(), form.eventTypeSet())
                    .orElseThrow(() -> UiSupport.notFound("Subscription"));
        } catch (InvalidDestinationException e) {
            model.addAttribute("form", form.view(id.toString(), Map.of("url", String.valueOf(e.getMessage()))));
            return "subscriptions/form";
        }
        return renderDetail(id, Notice.ok("Subscription updated"), model, response);
    }

    @PostMapping("/{id}/status")
    String changeStatus(@PathVariable UUID id, @RequestParam SubscriptionStatus status,
                        Model model, HttpServletResponse response) {
        statusUseCase.execute(id, status).orElseThrow(() -> UiSupport.notFound("Subscription"));
        Notice notice = switch (status) {
            case ENABLED -> Notice.ok("Subscription enabled: deliveries resume");
            case PAUSED -> Notice.warn("Subscription paused: new deliveries are discarded");
            case DISABLED -> Notice.warn("Subscription disabled: new deliveries are discarded");
        };
        return renderDetail(id, notice, model, response);
    }

    @PostMapping("/{id}/rotate-key")
    String rotateKey(@PathVariable UUID id, Model model, HttpServletResponse response) {
        var rotated = rotateUseCase.execute(id).orElseThrow(() -> UiSupport.notFound("Subscription"));
        Subscription s = subscriptionRepository.findById(id).orElseThrow(() -> UiSupport.notFound("Subscription"));
        model.addAttribute("revealed", new RevealedKey("New signing key",
                UiMapper.displayName(s) + " · " + UiMapper.keyLabel(rotated.signatureType()),
                rotated.signatureType() == SignatureType.ASYMMETRIC ? "public key" : "secret",
                rotated.verificationKey(), rotated.endpointId()));
        return renderDetail(id, null, model, response);
    }

    @PostMapping("/{id}/delete")
    String delete(@PathVariable UUID id) {
        String name = subscriptionRepository.findById(id).map(UiMapper::displayName).orElse(id.toString());
        if (!deleteUseCase.execute(id)) {
            throw UiSupport.notFound("Subscription");
        }
        return "redirect:" + UriComponentsBuilder.fromPath("/ui/subscriptions").queryParam("deleted", name)
                .encode().build().toUriString();
    }

    private String renderDetail(UUID id, @Nullable Notice notice, Model model, @Nullable HttpServletResponse response) {
        Subscription s = subscriptionRepository.findById(id).orElseThrow(() -> UiSupport.notFound("Subscription"));
        var deliveries = eventLogRepository.search(
                new WebhookEventLogRepository.Search(null, id, Set.of(), null, null, null), 0, RECENT_DELIVERIES);
        model.addAttribute("subscription", UiMapper.detail(s,
                deliveries.items().stream().map(log -> UiMapper.row(log, Map.of(id, s))).toList()));
        if (notice != null) {
            model.addAttribute("notice", notice);
        }
        if (response != null) {
            UiSupport.pushUrl(response, "/ui/subscriptions/" + id);
        }
        return "subscriptions/detail";
    }

    private List<Kpi> kpis() {
        Map<SubscriptionStatus, Long> byStatus = subscriptionRepository.countByStatus();
        Map<EventLogStatus, Long> deliveries = eventLogRepository.countByStatusSince(Instant.now().minus(Duration.ofDays(1)));
        long success = deliveries.getOrDefault(EventLogStatus.SUCCESS, 0L);
        long finished = success + deliveries.getOrDefault(EventLogStatus.FAILED, 0L)
                + deliveries.getOrDefault(EventLogStatus.DEAD_LETTER, 0L);
        long deadLetters = eventLogRepository.countByStatus(EventLogStatus.DEAD_LETTER);
        return List.of(
                new Kpi("Active subscriptions", UiMapper.number(byStatus.getOrDefault(SubscriptionStatus.ENABLED, 0L)), null, "accent"),
                new Kpi("Paused / disabled", UiMapper.number(byStatus.getOrDefault(SubscriptionStatus.PAUSED, 0L)),
                        "/ " + byStatus.getOrDefault(SubscriptionStatus.DISABLED, 0L), "neutral"),
                new Kpi("Delivery success · 24h", UiMapper.percent(success, finished),
                        UiMapper.number(finished) + " completed", "ok"),
                new Kpi("Dead letters", UiMapper.number(deadLetters), deadLetters == 0 ? "all clear" : "need a replay",
                        deadLetters == 0 ? "neutral" : "err"));
    }

    private List<Option> tenantOptions(@Nullable String selected) {
        return Stream.concat(Stream.of(new Option("", "All tenants", selected == null)),
                subscriptionRepository.findTenants().stream()
                        .map(t -> new Option(t, t, t.equals(selected)))).toList();
    }

    private static RevealedKey revealed(String title, SignatureType type, String key, @Nullable String endpointId,
                                        SubscriptionForm form) {
        return new RevealedKey(title, form.name() + " · " + form.tenantId(),
                type == SignatureType.ASYMMETRIC ? "public key" : "secret", key, endpointId);
    }
}
