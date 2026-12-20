package com.github.vanroy.hooksfoundry.endpoints.messaging.azure;

import org.junit.jupiter.api.Test;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.TypeReference;
import org.springframework.aot.hint.predicate.RuntimeHintsPredicates;

import static org.assertj.core.api.Assertions.assertThat;

class AzureNativeHintsTest {

    @Test
    void registersTheRestProxiesAndModelsOfTheAzureClients() {
        RuntimeHints hints = new RuntimeHints();
        new AzureNativeHints.Registrar().registerHints(hints, getClass().getClassLoader());

        for (String service : new String[]{
                "com.azure.storage.queue.implementation.QueuesImpl$QueuesService",
                "com.azure.storage.queue.implementation.MessagesImpl$MessagesService",
                "com.azure.storage.queue.implementation.MessageIdsImpl$MessageIdsService",
                "com.azure.storage.queue.implementation.ServicesImpl$ServicesService"}) {
            assertThat(RuntimeHintsPredicates.proxies().forInterfaces(TypeReference.of(service))).accepts(hints);
            assertThat(RuntimeHintsPredicates.reflection().onType(TypeReference.of(service))
                    .withMemberCategory(MemberCategory.INVOKE_DECLARED_METHODS)).accepts(hints);
        }
        assertThat(RuntimeHintsPredicates.reflection().onType(
                TypeReference.of("com.azure.storage.queue.models.QueueMessageItem"))).accepts(hints);
        assertThat(RuntimeHintsPredicates.proxies().forInterfaces(TypeReference.of(
                "com.azure.messaging.servicebus.administration.implementation.EntitiesImpl$EntitiesService"))).accepts(hints);
    }
}
