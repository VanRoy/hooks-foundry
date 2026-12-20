package com.github.vanroy.hooksfoundry.infrastructure;

import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.Signature;
import com.github.vanroy.hooksfoundry.endpoints.messaging.azure.AzureOAuthBearerLoginCallbackHandler;
import org.apache.kafka.clients.consumer.CooperativeStickyAssignor;
import org.jspecify.annotations.Nullable;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.aot.hint.TypeReference;
import org.springframework.aot.hint.BindingReflectionHintsRegistrar;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.ImportRuntimeHints;

/**
 * GraalVM native image metadata for what Spring cannot infer at build time: types serialized by the app's
 * own Jackson mappers, Kafka classes configured by name, and rule files on the classpath.
 */
@Configuration(proxyBeanMethods = false)
@ImportRuntimeHints(NativeHints.Registrar.class)
public class NativeHints {

    static class Registrar implements RuntimeHintsRegistrar {

        @Override
        public void registerHints(RuntimeHints hints, @Nullable ClassLoader classLoader) {
            // The app's own Jackson mappers (DeliveryCodec, SignaturesConverter) bind these through reflection
            new BindingReflectionHintsRegistrar().registerReflectionHints(hints.reflection(), Delivery.class, Signature.class);
            // Consumer partition.assignment.strategy is configured by class name (KafkaConfiguration)
            hints.reflection().registerType(TypeReference.of(CooperativeStickyAssignor.class),
                    MemberCategory.INVOKE_PUBLIC_CONSTRUCTORS);
            // Event Hubs: Entra ID login callback, configured by name (sasl.login.callback.handler.class)
            hints.reflection().registerType(TypeReference.of(AzureOAuthBearerLoginCallbackHandler.class),
                    MemberCategory.INVOKE_PUBLIC_CONSTRUCTORS);
            // Default rule location (classpath*:rules/*.yaml); production images read rules from files
            hints.resources().registerPattern("rules/*.yaml").registerPattern("rules/*.yml");
        }
    }
}
