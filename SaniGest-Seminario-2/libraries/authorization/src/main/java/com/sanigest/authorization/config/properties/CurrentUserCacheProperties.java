package com.sanigest.authorization.config.properties;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Cache of the actor's identity (JWT {@code (issuer, sub)} → internal UUID), resolved with {@code GetCurrentUser}.
 *
 * @param ttl it is also the maximum time an account that is suspended or has an unverified email can keep operating
 * here with an already cached entry: keep it short. Capped at 10 minutes for that reason.
 */
@ConfigurationProperties("sanigest.current-user-cache")
public record CurrentUserCacheProperties(@DefaultValue("60s") Duration ttl) {

    public CurrentUserCacheProperties {
        if (ttl == null || ttl.isNegative() || ttl.isZero() || ttl.compareTo(Duration.ofMinutes(10)) > 0) {
            throw new IllegalArgumentException("sanigest.current-user-cache.ttl must be between 1ms and 10m");
        }
    }
}
