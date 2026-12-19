package com.github.vanroy.hooksfoundry.endpoints.messaging;

import com.github.vanroy.hooksfoundry.endpoints.messaging.configuration.DeliveryProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RetryDelaysTest {

    private static final long NO_CAP = Long.MAX_VALUE;

    private final RetryDelays delays = new RetryDelays(retry());

    @Test
    void nominalDelaysGrowExponentiallyUpToMaxInterval() {
        assertThat(delays.nominalMillis(1)).isEqualTo(10_000);
        assertThat(delays.nominalMillis(2)).isEqualTo(20_000);
        assertThat(delays.nominalMillis(3)).isEqualTo(40_000);
        assertThat(delays.nominalMillis(20)).isEqualTo(3_600_000);
        assertThat(delays.upperBoundMillis(1)).isEqualTo(13_000);
    }

    @Test
    void delaysAreSpreadAroundTheNominalDelay() {
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            long delay = delays.nextDelayMillis(2, null, NO_CAP);
            assertThat(delay).isBetween(14_000L, 26_000L); // 20s ± 30%
            seen.add(delay);
        }
        assertThat(seen).hasSizeGreaterThan(50);
    }

    @Test
    void retryAfterPushesTheDelayLaterWithinTheCap() {
        assertThat(delays.nextDelayMillis(1, Duration.ofSeconds(12), NO_CAP)).isBetween(12_000L, 13_000L);
        assertThat(delays.nextDelayMillis(1, Duration.ofHours(2), NO_CAP)).isEqualTo(7_200_000L);
        assertThat(delays.nextDelayMillis(1, Duration.ofHours(2), delays.upperBoundMillis(1))).isEqualTo(13_000L);
    }

    private static DeliveryProperties.Retry retry() {
        var retry = new DeliveryProperties.Retry();
        retry.setMaxAttempts(30);
        retry.setInitialInterval(Duration.ofSeconds(10));
        retry.setMultiplier(2.0);
        retry.setMaxInterval(Duration.ofHours(1));
        retry.setJitter(0.3);
        return retry;
    }
}
