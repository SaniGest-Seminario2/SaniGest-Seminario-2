package com.sanigest.cache;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param enabled   sin Redis (tests, desarrollo mínimo) se usa {@link NoOpCacheService}
 * @param keyPrefix espacio de nombres del servicio; evita colisiones si varios servicios comparten la instancia
 */
@ConfigurationProperties("sanigest.cache")
public record CacheProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("sanigest") String keyPrefix) {

    public CacheProperties {
        if (keyPrefix == null || keyPrefix.isBlank() || !keyPrefix.matches("[a-z0-9-]+")) {
            throw new IllegalArgumentException("sanigest.cache.key-prefix debe ser [a-z0-9-]+");
        }
    }
}
