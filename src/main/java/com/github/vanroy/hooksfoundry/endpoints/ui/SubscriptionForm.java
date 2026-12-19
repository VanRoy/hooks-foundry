package com.github.vanroy.hooksfoundry.endpoints.ui;

import com.github.vanroy.hooksfoundry.endpoints.ui.views.Views.SubscriptionFormView;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;
import org.jspecify.annotations.Nullable;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Create / edit form of the console. Same constraints as the REST API, plus required fields.
 *
 * @param eventTypes    comma, space or newline separated
 * @param signatureType {@code symmetric} or {@code asymmetric}, creation only
 * @param secret        optional {@code whsec_} secret, creation only
 */
record SubscriptionForm(
        @NotBlank(message = "is required") @Size(max = 255) @Nullable String tenantId,
        @NotBlank(message = "is required") @Size(max = 255) @Nullable String name,
        @NotBlank(message = "is required") @Size(max = 2048)
        @URL(regexp = "^https?://.*", message = "must be a valid http(s) URL") @Nullable String url,
        @Nullable String eventTypes,
        @Pattern(regexp = "^(symmetric|asymmetric)?$", message = "must be symmetric or asymmetric") @Nullable String signatureType,
        @Pattern(regexp = "^(whsec_[A-Za-z0-9+/]+={0,2})?$", message = "must be a Standard Webhooks secret (whsec_<base64>)")
        @Nullable String secret
) {

    static SubscriptionForm empty() {
        return new SubscriptionForm("", "", "", "", "symmetric", "");
    }

    Set<String> eventTypeSet() {
        if (eventTypes == null) {
            return Set.of();
        }
        return Arrays.stream(eventTypes.split("[,\\s]+"))
                .map(String::strip)
                .filter(type -> !type.isEmpty())
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
    }

    boolean asymmetric() {
        return "asymmetric".equals(signatureType);
    }

    SubscriptionFormView view(@Nullable String id, @Nullable BindingResult result) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (result != null) {
            for (FieldError error : result.getFieldErrors()) {
                errors.putIfAbsent(error.getField(), String.valueOf(error.getDefaultMessage()));
            }
        }
        return view(id, errors);
    }

    SubscriptionFormView view(@Nullable String id, Map<String, String> errors) {
        return new SubscriptionFormView(id, UiSupport.nullToEmpty(tenantId), UiSupport.nullToEmpty(name),
                UiSupport.nullToEmpty(url), String.join(", ", eventTypeSet()),
                asymmetric() ? "asymmetric" : "symmetric", UiSupport.nullToEmpty(secret), errors);
    }
}
