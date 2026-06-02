package com.github.vanroy.hooksfoundry.adapters.persistence.entities;

import java.time.Instant;
import java.util.UUID;

public class WebhookEventLogEntity {

    private UUID id;
    private UUID subscriptionId;
    private UUID eventId;
    private String destination;
    private String status;
    private int attemptCount;
    private Instant lastAttemptAt;
    private String errorMessage;
    private String payload;
    private String signature;
    private Instant createdAt;

    public WebhookEventLogEntity() {
    }

    public WebhookEventLogEntity(UUID id, UUID subscriptionId, UUID eventId, String destination,
                                  String status, int attemptCount, Instant lastAttemptAt,
                                  String errorMessage, String payload, String signature,
                                  Instant createdAt) {
        this.id = id;
        this.subscriptionId = subscriptionId;
        this.eventId = eventId;
        this.destination = destination;
        this.status = status;
        this.attemptCount = attemptCount;
        this.lastAttemptAt = lastAttemptAt;
        this.errorMessage = errorMessage;
        this.payload = payload;
        this.signature = signature;
        this.createdAt = createdAt;
     }

    public UUID getId() {
        return id;
     }

    public void setId(UUID id) {
        this.id = id;
     }

    public UUID getSubscriptionId() {
        return subscriptionId;
     }

    public void setSubscriptionId(UUID subscriptionId) {
        this.subscriptionId = subscriptionId;
     }

    public UUID getEventId() {
        return eventId;
     }

    public void setEventId(UUID eventId) {
        this.eventId = eventId;
     }

    public String getDestination() {
        return destination;
     }

    public void setDestination(String destination) {
        this.destination = destination;
     }

    public String getStatus() {
        return status;
     }

    public void setStatus(String status) {
        this.status = status;
     }

    public int getAttemptCount() {
        return attemptCount;
     }

    public void setAttemptCount(int attemptCount) {
        this.attemptCount = attemptCount;
     }

    public Instant getLastAttemptAt() {
        return lastAttemptAt;
     }

    public void setLastAttemptAt(Instant lastAttemptAt) {
        this.lastAttemptAt = lastAttemptAt;
     }

    public String getErrorMessage() {
        return errorMessage;
     }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
     }

    public String getPayload() {
        return payload;
     }

    public void setPayload(String payload) {
        this.payload = payload;
     }

    public String getSignature() {
        return signature;
     }

    public void setSignature(String signature) {
        this.signature = signature;
     }

    public Instant getCreatedAt() {
        return createdAt;
     }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
     }
}
