package com.sanigest.purchasing.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Caché de la identidad del actor (JWT {@code (issuer, sub)} → UUID interno), resuelta con {@code GetCurrentUser}.
 *
 * @param ttl es también el tiempo máximo que una cuenta suspendida o con correo sin verificar puede seguir operando
 *            aquí con una entrada ya cacheada: mantenerlo corto. Tope de 10 minutos por esa razón.
 */
@ConfigurationProperties("purchasing.current-user-cache")
public record CurrentUserCacheProperties(@DefaultValue("60s") Duration ttl) {

    public CurrentUserCacheProperties {
        if (ttl == null || ttl.isNegative() || ttl.isZero() || ttl.compareTo(Duration.ofMinutes(10)) > 0) {
            throw new IllegalArgumentException("purchasing.current-user-cache.ttl debe estar entre 1ms y 10m");
        }
    }
}
