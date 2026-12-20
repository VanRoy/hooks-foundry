package com.github.vanroy.hooksfoundry.endpoints.messaging;

import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.InputEvent;
import com.github.vanroy.hooksfoundry.domain.usecases.DeliverEventUseCase;
import com.github.vanroy.hooksfoundry.domain.usecases.ProcessInputEventUseCase;
import com.github.vanroy.hooksfoundry.endpoints.messaging.input.DecodedInput;
import com.github.vanroy.hooksfoundry.endpoints.messaging.input.InputDecoder;
import com.github.vanroy.hooksfoundry.endpoints.messaging.input.InputFormat;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

/**
 * What every connector does with a message, whatever its transport: unwrap the envelope, match the
 * rules, fan out, store the deliveries and attempt them. Once this returns, the connector acknowledges
 * the message: deliveries that failed are retried from the delivery log, not from the transport.
 */
@Component
public class InboundProcessor {

    private final ProcessInputEventUseCase processInputEventUseCase;
    private final DeliverEventUseCase deliverEventUseCase;

    public InboundProcessor(ProcessInputEventUseCase processInputEventUseCase,
                            DeliverEventUseCase deliverEventUseCase) {
        this.processInputEventUseCase = processInputEventUseCase;
        this.deliverEventUseCase = deliverEventUseCase;
    }

    /**
     * @param transportId identifier of the message on its transport, used to derive event ids when the
     *                    envelope carries no producer id (e.g. {@code topic/partition/offset}, SQS message id)
     * @throws UnprocessableInputException when the message can never be processed
     * @throws RuntimeException            on an unexpected failure (database down): the message must be
     *                                     processed again
     */
    public void processEvent(String connector, InputFormat format, byte[] body, String transportId) {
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
        deliverEventUseCase.deliverNew(deliveries);
    }
}
