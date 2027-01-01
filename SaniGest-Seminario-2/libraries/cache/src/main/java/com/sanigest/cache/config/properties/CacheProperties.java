package com.sanigest.cache.config.properties;

import com.sanigest.cache.service.NoOpCacheService;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param enabled   without Redis (tests, minimal development) {@link NoOpCacheService} is used
 * @param keyPrefix the service's namespace; avoids collisions if several services share the instance
 */
@ConfigurationProperties("sanigest.cache")
public record CacheProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("sanigest") String keyPrefix) {

    public CacheProperties {
        if (keyPrefix == null || keyPrefix.isBlank() || !keyPrefix.matches("[a-z0-9-]+")) {
            throw new IllegalArgumentException("sanigest.cache.key-prefix must be [a-z0-9-]+");
        }
    }
}
