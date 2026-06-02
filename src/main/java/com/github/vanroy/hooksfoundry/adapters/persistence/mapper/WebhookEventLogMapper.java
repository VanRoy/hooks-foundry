package com.github.vanroy.hooksfoundry.adapters.persistence.mapper;

import com.github.vanroy.hooksfoundry.adapters.persistence.entities.WebhookEventLogEntity;
import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;

public class WebhookEventLogMapper {

    public static EventLog toEventModel(WebhookEventLogEntity entity) {
        return EventLog.builder()
                 .id(entity.getId())
                 .subscriptionId(entity.getSubscriptionId())
                 .eventId(entity.getEventId())
                 .destination(entity.getDestination())
                 .status(EventLogStatus.valueOf(entity.getStatus()))
                 .attemptCount(entity.getAttemptCount())
                 .lastAttemptAt(entity.getLastAttemptAt())
                 .errorMessage(entity.getErrorMessage())
                 .payload(entity.getPayload())
                 .signature(entity.getSignature())
                 .createdAt(entity.getCreatedAt())
                 .build();
     }

    public static WebhookEventLogEntity toEntity(EventLog model) {
        WebhookEventLogEntity entity = new WebhookEventLogEntity();
        entity.setId(model.getId());
        entity.setSubscriptionId(model.getSubscriptionId());
        entity.setEventId(model.getEventId());
        entity.setDestination(model.getDestination());
        entity.setStatus(model.getStatus().name());
        entity.setAttemptCount(model.getAttemptCount());
        entity.setLastAttemptAt(model.getLastAttemptAt());
        entity.setErrorMessage(model.getErrorMessage());
        entity.setPayload(model.getPayload());
        entity.setSignature(model.getSignature());
        entity.setCreatedAt(model.getCreatedAt());
        return entity;
     }
}
