package com.github.vanroy.hooksfoundry.domain.events;

public enum EventLogStatus {
     PENDING,
     SUCCESS,
     /** Last attempt failed with a transient error; another attempt is scheduled. */
     RETRYING,
     FAILED,
     DEAD_LETTER,
     /** Subscription was disabled or deleted before the delivery could be sent. */
     DISCARDED
}
