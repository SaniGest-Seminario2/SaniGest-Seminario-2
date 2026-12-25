package com.sanigest.gateway.ratelimit;

import java.time.Duration;

import reactor.core.publisher.Mono;

/** Contador de ventana fija: suma una solicitud a {@code key} y devuelve el total de la ventana actual. */
public interface RequestCounter {

    /** La clave ya identifica la ventana; {@code ttl} solo garantiza que el contador expire. */
    Mono<Long> increment(String key, Duration ttl);
}
