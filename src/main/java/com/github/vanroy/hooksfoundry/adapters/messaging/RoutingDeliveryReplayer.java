package com.github.vanroy.hooksfoundry.adapters.messaging;

import com.github.vanroy.hooksfoundry.domain.models.Delivery;
import com.github.vanroy.hooksfoundry.domain.ports.DeliveryReplayer;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Routes a replayed delivery to the transport of the connector it came from.
 */
@Component
public class RoutingDeliveryReplayer implements DeliveryReplayer {

    private final ObjectProvider<ReplayTarget> targets;

    public RoutingDeliveryReplayer(ObjectProvider<ReplayTarget> targets) {
        this.targets = targets;
    }

    @Override
    public boolean canReplay(@Nullable String connector) {
        return target(connector).isPresent();
    }

    @Override
    public void replay(Delivery delivery) {
        target(delivery.connector())
                .orElseThrow(() -> new IllegalStateException(
                        "No configured connector can replay deliveries of connector " + delivery.connector()))
                .enqueue(delivery);
    }

    private Optional<ReplayTarget> target(@Nullable String connector) {
        return targets.orderedStream().filter(t -> t.handles(connector)).findFirst();
    }
}
