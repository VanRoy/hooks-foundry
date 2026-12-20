package com.github.vanroy.hooksfoundry.endpoints.apis.dtos;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.vanroy.hooksfoundry.domain.usecases.SendTestWebhookUseCase;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * @param webhookId  {@code webhook-id} header of the test webhook
 * @param delivered  whether the endpoint answered with a 2xx
 * @param httpStatus status of the endpoint's error response, if it answered
 * @param error      why the delivery failed
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TestWebhookResponseBody(UUID webhookId, boolean delivered, @Nullable Integer httpStatus,
                                      @Nullable String error) {

    public static TestWebhookResponseBody of(SendTestWebhookUseCase.Result result) {
        return new TestWebhookResponseBody(result.eventId(), result.delivered(), result.httpStatus(), result.error());
    }
}
