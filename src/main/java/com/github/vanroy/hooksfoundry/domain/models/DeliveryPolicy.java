package com.github.vanroy.hooksfoundry.domain.models;

import java.time.Duration;

/**
 * @param retry retry schedule of failed deliveries
 * @param lease how long a delivery being attempted is reserved: it becomes due again after that if its
 *              attempt was never recorded (instance crashed), so it must exceed the longest HTTP attempt
 */
public record DeliveryPolicy(RetryPolicy retry, Duration lease) {
}
