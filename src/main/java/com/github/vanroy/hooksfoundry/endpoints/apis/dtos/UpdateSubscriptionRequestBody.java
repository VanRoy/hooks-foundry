package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;
import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * Replaces what a subscription receives and where. Signing keys and status have their own endpoints.
 *
 * @param eventTypes event types to receive; none when absent
 */
public record UpdateSubscriptionRequestBody(
        @NotBlank @Size(max = 2048) @URL(regexp = "^https?://.*", message = "must be a valid http(s) URL") String url,
        @NotBlank @Size(max = 255) String name,
        @Nullable Set<String> eventTypes) {

    public Set<String> eventTypeSet() {
        return eventTypes == null ? Set.of() : eventTypes;
    }
}
