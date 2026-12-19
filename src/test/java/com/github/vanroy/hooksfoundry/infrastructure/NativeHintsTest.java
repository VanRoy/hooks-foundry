package com.github.vanroy.hooksfoundry.infrastructure;

import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.models.Signature;
import org.apache.kafka.clients.consumer.CooperativeStickyAssignor;
import org.junit.jupiter.api.Test;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.predicate.RuntimeHintsPredicates;

import static org.assertj.core.api.Assertions.assertThat;

class NativeHintsTest {

    @Test
    void registersWhatTheNativeImageNeeds() {
        RuntimeHints hints = new RuntimeHints();
        new NativeHints.Registrar().registerHints(hints, getClass().getClassLoader());

        assertThat(RuntimeHintsPredicates.reflection().onType(CooperativeStickyAssignor.class)
                .withMemberCategory(MemberCategory.INVOKE_PUBLIC_CONSTRUCTORS)).accepts(hints);
        assertThat(RuntimeHintsPredicates.reflection().onType(Delivery.class)).accepts(hints);
        assertThat(RuntimeHintsPredicates.reflection().onType(Signature.class)).accepts(hints);
        assertThat(RuntimeHintsPredicates.resource().forResource("rules/orders.yaml")).accepts(hints);
    }
}
