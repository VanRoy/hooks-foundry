package com.github.vanroy.hooksfoundry.endpoints.messaging.input;

import com.github.vanroy.hooksfoundry.endpoints.messaging.UnprocessableInputException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InputDecoderTest {

    @Test
    void rawKeepsTheBodyWithoutId() {
        DecodedInput decoded = InputDecoder.decode(InputFormat.RAW, bytes("{\"a\":1}"));
        assertThat(text(decoded)).isEqualTo("{\"a\":1}");
        assertThat(decoded.nativeId()).isNull();
    }

    @Test
    void snsUnwrapsTheNotificationMessage() {
        DecodedInput decoded = InputDecoder.decode(InputFormat.SNS, bytes("""
                {"Type": "Notification", "MessageId": "m-1", "TopicArn": "arn:aws:sns:us-east-1:1:t",
                 "Message": "{\\"type\\":\\"order.created\\"}"}"""));
        assertThat(text(decoded)).isEqualTo("{\"type\":\"order.created\"}");
        assertThat(decoded.nativeId()).isEqualTo("m-1");
    }

    @Test
    void snsWithRawMessageDeliveryIsTheEventItself() {
        DecodedInput decoded = InputDecoder.decode(InputFormat.SNS, bytes("{\"type\":\"order.created\"}"));
        assertThat(text(decoded)).isEqualTo("{\"type\":\"order.created\"}");
        assertThat(decoded.nativeId()).isNull();
    }

    @Test
    void eventBridgeKeepsTheEnvelopeAndUsesItsId() {
        String event = """
                {"version": "0", "id": "e-1", "detail-type": "order.created", "source": "shop", "detail": {"a": 1}}""";
        DecodedInput decoded = InputDecoder.decode(InputFormat.EVENTBRIDGE, bytes(event));
        assertThat(text(decoded)).isEqualTo(event);
        assertThat(decoded.nativeId()).isEqualTo("e-1");
    }

    @Test
    void cloudEventIdIsScopedBySource() {
        DecodedInput decoded = InputDecoder.decode(InputFormat.CLOUDEVENTS, bytes("""
                {"specversion": "1.0", "id": "c-1", "source": "/orders", "type": "order.created", "data": {}}"""));
        assertThat(decoded.nativeId()).isEqualTo("/orders/c-1");
    }

    @Test
    void rejectsMessagesNotMatchingTheFormat() {
        assertThatThrownBy(() -> InputDecoder.decode(InputFormat.EVENTBRIDGE, bytes("{\"type\":\"x\"}")))
                .isInstanceOf(UnprocessableInputException.class);
        assertThatThrownBy(() -> InputDecoder.decode(InputFormat.CLOUDEVENTS, bytes("{\"id\":\"1\",\"source\":\"s\"}")))
                .isInstanceOf(UnprocessableInputException.class);
        assertThatThrownBy(() -> InputDecoder.decode(InputFormat.SNS, bytes("not json")))
                .isInstanceOf(UnprocessableInputException.class);
        assertThatThrownBy(() -> InputDecoder.decode(InputFormat.RAW, new byte[0]))
                .isInstanceOf(UnprocessableInputException.class);
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static String text(DecodedInput decoded) {
        return new String(decoded.payload(), StandardCharsets.UTF_8);
    }
}
