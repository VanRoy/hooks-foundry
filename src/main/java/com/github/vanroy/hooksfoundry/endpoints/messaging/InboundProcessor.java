package com.github.vanroy.hooksfoundry.endpoints.messaging;

import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.DeliveryResult;
import com.github.vanroy.hooksfoundry.domain.models.InputEvent;
import com.github.vanroy.hooksfoundry.domain.usecases.DeliverInPlaceUseCase;
import com.github.vanroy.hooksfoundry.domain.usecases.ProcessInputEventUseCase;
import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.DeliveryProperties;
import com.github.vanroy.hooksfoundry.endpoints.messaging.input.DecodedInput;
import com.github.vanroy.hooksfoundry.endpoints.messaging.input.InputDecoder;
import com.github.vanroy.hooksfoundry.endpoints.messaging.input.InputFormat;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

/**
 * What every connector does with a message, whatever its transport: unwrap the envelope, match the
 * rules, fan out, and attempt the deliveries in place. The connector then acknowledges the message
 * or reschedules the deliveries that need another attempt.
 */
@Component
public class InboundProcessor {

    private final ProcessInputEventUseCase processInputEventUseCase;
    private final DeliverInPlaceUseCase deliverInPlaceUseCase;
    private final RetryDelays retryDelays;

    public InboundProcessor(ProcessInputEventUseCase processInputEventUseCase,
                            DeliverInPlaceUseCase deliverInPlaceUseCase,
                            DeliveryProperties properties) {
        this.processInputEventUseCase = processInputEventUseCase;
        this.deliverInPlaceUseCase = deliverInPlaceUseCase;
        this.retryDelays = new RetryDelays(properties.getRetry());
    }

    /**
     * @param transportId identifier of the message on its transport, used to derive event ids when the
     *                    envelope carries no producer id (e.g. {@code topic/partition/offset}, SQS message id)
     * @param attempt     1-based attempt number of the deliveries of this message
     * @throws UnprocessableInputException when the message can never be processed
     */
    public List<DeliveryResult> processEvent(String connector, InputFormat format, byte[] body,
                                             String transportId, int attempt) {
        DecodedInput decoded = InputDecoder.decode(format, body);
        InputEvent inputEvent;
        try {
            inputEvent = InputEvent.of(decoded.payload());
        } catch (IOException e) {
            throw new UnprocessableInputException("Input event is not valid JSON: " + e.getMessage(), e);
        }
        // A producer id is stable across redeliveries and transports; the transport id only across redeliveries
        String sourceId = decoded.nativeId() != null ? connector + "/" + decoded.nativeId() : transportId;
        List<Delivery> deliveries = processInputEventUseCase.plan(inputEvent, sourceId, connector);
        return deliverInPlaceUseCase.deliver(deliveries, attempt, retryDelays.maxAttempts());
    }

    /** A single delivery rescheduled (retry) or replayed. */
    public DeliveryResult processDelivery(Delivery delivery, int attempt) {
        return deliverInPlaceUseCase.deliver(List.of(delivery), attempt, retryDelays.maxAttempts()).getFirst();
    }

    public RetryDelays retryDelays() {
        return retryDelays;
    }
}
