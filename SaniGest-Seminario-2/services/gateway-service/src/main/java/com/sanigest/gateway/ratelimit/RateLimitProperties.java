package com.sanigest.gateway.ratelimit;

import jakarta.validation.constraints.Positive;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Límite de solicitudes por usuario autenticado ({@code sub} del JWT), en ventanas fijas de {@code window}.
 *
 * @param enabled  sin {@code true} el filtro no se registra y el gateway no usa Redis
 * @param requests solicitudes de cualquier método por usuario y ventana
 * @param writes   de ellas, cuántas pueden ser escrituras (POST, PUT, PATCH, DELETE)
 * @param window   duración de la ventana
 * @param timeout  espera máxima a Redis; pasado ese tiempo la solicitud sigue (fail-open)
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
            throw new IllegalArgumentException("gateway.rate-limit.window debe ser de al menos 1s");
        }
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("gateway.rate-limit.timeout debe ser positivo");
        }
    }
}
