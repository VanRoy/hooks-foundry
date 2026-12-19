package com.github.vanroy.hooksfoundry.adapters.persistence.mapper;

import com.github.vanroy.hooksfoundry.adapters.persistence.entities.WebhookEventLogEntity;
import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;

public class WebhookEventLogMapper {

    public static EventLog toEventModel(WebhookEventLogEntity entity) {
        return EventLog.builder()
                .id(entity.id())
                .subscriptionId(entity.subscriptionId())
                .eventId(entity.eventId())
                .eventType(entity.eventType())
                .destination(entity.destination())
                .status(EventLogStatus.valueOf(entity.status()))
                .attemptCount(entity.attemptCount())
                .lastAttemptAt(entity.lastAttemptAt())
                .lastHttpStatus(entity.lastHttpStatus())
                .errorMessage(entity.errorMessage())
                .payload(entity.payload())
                .signature(entity.signature())
                .connector(entity.connector())
                .createdAt(entity.createdAt())
                .build();
    }
}
