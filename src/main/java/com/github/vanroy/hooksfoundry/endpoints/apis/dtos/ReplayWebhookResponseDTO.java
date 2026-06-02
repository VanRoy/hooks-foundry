package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import java.util.UUID;

public class ReplayWebhookResponseDTO {

    private UUID webhookId;
    private boolean replayed;
    private int attemptCount;
    private String status;

    public ReplayWebhookResponseDTO() {
    }

    public ReplayWebhookResponseDTO(UUID webhookId, boolean replayed, int attemptCount, String status) {
        this.webhookId = webhookId;
        this.replayed = replayed;
        this.attemptCount = attemptCount;
        this.status = status;
    }

    public UUID getWebhookId() {
        return webhookId;
    }

    public void setWebhookId(UUID webhookId) {
        this.webhookId = webhookId;
    }

    public boolean isReplayed() {
        return replayed;
    }

    public void setReplayed(boolean replayed) {
        this.replayed = replayed;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public void setAttemptCount(int attemptCount) {
        this.attemptCount = attemptCount;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}