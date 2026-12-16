package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import java.util.UUID;

public record ReplayWebhookResponseDTO(UUID webhookId, boolean replayed, int attemptCount, String status) {
}
