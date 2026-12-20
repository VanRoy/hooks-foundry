package com.github.vanroy.hooksfoundry.endpoints.dispatcher;

import com.github.vanroy.hooksfoundry.domain.models.DeliveryPolicy;
import com.github.vanroy.hooksfoundry.domain.models.RetryPolicy;
import com.github.vanroy.hooksfoundry.domain.ports.WebhookEventLogRepository;
import com.github.vanroy.hooksfoundry.domain.usecases.DeliverEventUseCase;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DeliveryProperties.class)
public class DeliveryConfiguration {

    /** Margin of the default lease over the longest HTTP attempt (signing, recording the outcome). */
    static final Duration LEASE_MARGIN = Duration.ofSeconds(30);

    @Bean
    DeliveryPolicy deliveryPolicy(DeliveryProperties properties) {
        DeliveryProperties.Retry retry = properties.getRetry();
        return new DeliveryPolicy(
                new RetryPolicy(retry.getMaxAttempts(), retry.getInitialInterval(), retry.getMultiplier(),
                        retry.getMaxInterval(), retry.getJitter()),
                lease(properties));
    }

    @Bean
    DeliveryDispatcher deliveryDispatcher(WebhookEventLogRepository repository, DeliverEventUseCase deliverEventUseCase,
                                          DeliveryPolicy policy, DeliveryProperties properties) {
        DeliveryProperties.Dispatcher dispatcher = properties.getDispatcher();
        if (dispatcher.getBatchSize() < 1 || dispatcher.getConcurrency() < 1) {
            throw new IllegalStateException(
                    "hooks-foundry.delivery.dispatcher.batch-size and concurrency must be at least 1");
        }
        return new DeliveryDispatcher(repository, deliverEventUseCase, policy.lease(), dispatcher.getPollInterval(),
                dispatcher.getBatchSize(), dispatcher.getConcurrency());
    }

    static Duration lease(DeliveryProperties properties) {
        DeliveryProperties.Http http = properties.getHttp();
        Duration attempt = http.getConnectTimeout().plus(http.getReadTimeout());
        Duration lease = properties.getDispatcher().getLease();
        if (lease == null) {
            return attempt.plus(LEASE_MARGIN);
        }
        if (lease.compareTo(attempt) <= 0) {
            // A delivery still being attempted would be claimed again, and sent twice
            throw new IllegalStateException("hooks-foundry.delivery.dispatcher.lease (" + lease
                    + ") must exceed the HTTP connect + read timeouts (" + attempt + ")");
        }
        return lease;
    }
}
