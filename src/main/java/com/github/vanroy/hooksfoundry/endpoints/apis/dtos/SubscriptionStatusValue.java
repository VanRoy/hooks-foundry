package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import com.github.vanroy.hooksfoundry.domain.models.SubscriptionStatus;

/**
 * Lowercase status of a subscription in the API. Only {@code enabled} subscriptions receive webhooks.
 */
public enum SubscriptionStatusValue {
    enabled(SubscriptionStatus.ENABLED),
    paused(SubscriptionStatus.PAUSED),
    disabled(SubscriptionStatus.DISABLED);

    private final SubscriptionStatus status;

    SubscriptionStatusValue(SubscriptionStatus status) {
        this.status = status;
    }

    public SubscriptionStatus toModel() {
        return status;
    }

    public static SubscriptionStatusValue of(SubscriptionStatus status) {
        return switch (status) {
            case ENABLED -> enabled;
            case PAUSED -> paused;
            case DISABLED -> disabled;
        };
    }
}
