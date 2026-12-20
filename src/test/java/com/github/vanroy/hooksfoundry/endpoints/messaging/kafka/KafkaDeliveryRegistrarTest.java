package com.github.vanroy.hooksfoundry.endpoints.messaging.kafka;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanRegistry;
import org.springframework.mock.env.MockEnvironment;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The retry topic beans are decided from the runtime environment (not frozen at native image build
 * time, as a {@code @Conditional} would be).
 */
class KafkaDeliveryRegistrarTest {

    @Test
    void registersNothingWithoutKafkaConnectors() {
        BeanRegistry registry = mock(BeanRegistry.class);

        new KafkaDeliveryConfiguration.KafkaDeliveryRegistrar().register(registry, new MockEnvironment());

        verify(registry, never()).registerBean(anyString(), any(Class.class), any());
    }

    @Test
    void registersTheRetryTopicsWithKafkaConnectors() {
        BeanRegistry registry = mock(BeanRegistry.class);
        MockEnvironment environment = new MockEnvironment()
                .withProperty("hooks-foundry.connectors.kafka[0].name", "main")
                .withProperty("hooks-foundry.connectors.kafka[0].servers", "localhost:9092");

        new KafkaDeliveryConfiguration.KafkaDeliveryRegistrar().register(registry, environment);

        verify(registry).registerBean(eq(KafkaDeliveryConfiguration.RETRY_CONTAINER), any(Class.class), any());
        verify(registry).registerBean(eq("deliveryKafkaAdmin"), any(Class.class), any());
    }
}
