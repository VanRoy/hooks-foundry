package com.github.vanroy.hooksfoundry.domain.events;

import java.util.EnumSet;
import java.util.Set;

public enum EventLogStatus {
     /** Not attempted yet, or replayed: the next attempt is due at its {@code next_attempt_at}. */
     PENDING,
     SUCCESS,
     /** Last attempt failed with a transient error; another attempt is scheduled. */
     RETRYING,
     /** Test webhook that failed (test webhooks are never retried). */
     FAILED,
     /** Permanent failure, or retries exhausted: nothing more is attempted unless it is replayed. */
     DEAD_LETTER,
     /** Subscription was disabled or deleted before the delivery could be sent. */
     DISCARDED;

     /** Statuses of deliveries with an attempt still to come. */
     public static final Set<EventLogStatus> ACTIVE = EnumSet.of(PENDING, RETRYING);
}
