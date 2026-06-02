package com.github.vanroy.hooksfoundry.domain.usecases;

import java.util.UUID;

public record ReplayWebhookResponseDTO(
    UUID webhookId,
    boolean success,
    int attemptCount,
    String status
) {}
