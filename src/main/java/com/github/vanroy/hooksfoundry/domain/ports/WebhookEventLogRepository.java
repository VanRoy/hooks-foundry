package com.github.vanroy.hooksfoundry.domain.ports;

import com.github.vanroy.hooksfoundry.domain.events.EventLog;
import com.github.vanroy.hooksfoundry.domain.events.EventLogStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WebhookEventLogRepository {

    EventLog create(EventLog eventLog);

    List<EventLog> findBySubscriptionId(UUID subscriptionId);

    List<EventLog> findByStatus(EventLogStatus status);

    Optional<EventLog> findById(UUID id);

    EventLog updateStatus(UUID id, EventLogStatus status, String errorMessage);

    EventLog incrementAttempt(UUID id);
}
