package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import jakarta.validation.constraints.NotNull;

/**
 * @param status {@code enabled} resumes deliveries; {@code paused} and {@code disabled} discard new ones
 */
public record ChangeStatusRequestBody(@NotNull SubscriptionStatusValue status) {
}
