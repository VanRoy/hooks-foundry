package com.github.vanroy.hooksfoundry.domain.models;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RetryPolicyTest {

    private final RetryPolicy policy = new RetryPolicy(30, Duration.ofSeconds(10), 2.0, Duration.ofHours(1), 0.3);

    @Test
    void nominalDelaysGrowExponentiallyUpToMaxInterval() {
        assertThat(policy.nominalDelay(1)).isEqualTo(Duration.ofSeconds(10));
        assertThat(policy.nominalDelay(2)).isEqualTo(Duration.ofSeconds(20));
        assertThat(policy.nominalDelay(3)).isEqualTo(Duration.ofSeconds(40));
        assertThat(policy.nominalDelay(20)).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void delaysAreSpreadAroundTheNominalDelay() {
        Set<Duration> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            Duration delay = policy.nextDelay(2, null);
            assertThat(delay).isBetween(Duration.ofSeconds(14), Duration.ofSeconds(26)); // 20s ± 30%
            seen.add(delay);
        }
        assertThat(seen).hasSizeGreaterThan(50);
    }

    @Test
    void retryAfterPushesTheDelayLaterUpToMaxInterval() {
        assertThat(policy.nextDelay(1, Duration.ofSeconds(12)))
                .isBetween(Duration.ofSeconds(12), Duration.ofSeconds(13));
        assertThat(policy.nextDelay(1, Duration.ofHours(2))).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void lastAttemptCannotBeRetried() {
        assertThat(policy.canRetry(29)).isTrue();
        assertThat(policy.canRetry(30)).isFalse();
        assertThat(new RetryPolicy(1, Duration.ofSeconds(1), 2, Duration.ofSeconds(1), 0).canRetry(1)).isFalse();
    }
}
