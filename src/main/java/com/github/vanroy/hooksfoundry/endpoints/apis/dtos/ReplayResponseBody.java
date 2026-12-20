package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import java.util.UUID;

/**
 * @param deliveryId   the delivery replayed
 * @param replayed     whether it was queued again
 * @param attemptCount attempts made before the replay
 * @param status       {@code QUEUED}, {@code NOT_FOUND}, {@code ALREADY_SUCCESSFUL} or {@code NOT_REPLAYABLE}
 */
public record ReplayResponseBody(UUID deliveryId, boolean replayed, int attemptCount, String status) {
}
