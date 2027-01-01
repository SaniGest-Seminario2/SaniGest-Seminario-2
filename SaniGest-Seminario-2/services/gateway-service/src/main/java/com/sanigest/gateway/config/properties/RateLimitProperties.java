package com.sanigest.gateway.config.properties;

import jakarta.validation.constraints.Positive;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Request limit per authenticated user (the JWT's {@code sub}), in fixed windows of {@code window}.
 *
 * @param enabled  without {@code true} the filter is not registered and the gateway does not use Redis
 * @param requests requests of any method per user and window
 * @param writes   how many of them can be writes (POST, PUT, PATCH, DELETE)
 * @param window   duration of the window
 * @param timeout  maximum wait for Redis; past that time the request goes on (fail-open)
 */
@Validated
@ConfigurationProperties("gateway.rate-limit")
public record RateLimitProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("300") @Positive int requests,
        @DefaultValue("60") @Positive int writes,
        @DefaultValue("1m") Duration window,
        @DefaultValue("200ms") Duration timeout) {

    public RateLimitProperties {
        if (window.compareTo(Duration.ofSeconds(1)) < 0) {
            throw new IllegalArgumentException("gateway.rate-limit.window must be at least 1s");
        }
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("gateway.rate-limit.timeout must be positive");
        }
    }
}
