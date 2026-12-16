package com.sanigest.cache;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import tools.jackson.databind.json.JsonMapper;

/**
 * Implementación sobre Redis (Lettuce). El timeout de comando ({@code spring.data.redis.timeout}) acota cada
 * operación: es lo que hace que un Redis lento o caído no frene la solicitud.
 * <p>
 * Los valores se guardan como JSON. Un valor ilegible (cambio de esquema del record) se trata como fallo de caché y
 * se borra, para que la siguiente escritura lo reemplace.
 */
public class RedisCacheService implements CacheService {

    private static final Logger log = LoggerFactory.getLogger(RedisCacheService.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final String prefix;
    private final Counter hits;
    private final Counter misses;
    private final MeterRegistry meters;

    public RedisCacheService(StringRedisTemplate redis, JsonMapper json, CacheProperties properties,
            MeterRegistry meters) {
        this.redis = Objects.requireNonNull(redis, "redis");
        this.json = Objects.requireNonNull(json, "json");
        this.prefix = properties.keyPrefix() + ":";
        this.meters = Objects.requireNonNull(meters, "meters");
        this.hits = meters.counter("sanigest.cache.get", "outcome", "hit");
        this.misses = meters.counter("sanigest.cache.get", "outcome", "miss");
    }

    @Override
    public <T> Optional<T> get(String key, Class<T> type) {
        String raw;
        try {
            raw = redis.opsForValue().get(prefix + key);
        } catch (RuntimeException e) {
            failure("get", e);
            return Optional.empty();
        }
        if (raw == null) {
            misses.increment();
            return Optional.empty();
        }
        try {
            T value = json.readValue(raw, type);
            hits.increment();
            return Optional.of(value);
        } catch (RuntimeException e) {
            failure("deserialize", e);
            evict(key);
            return Optional.empty();
        }
    }

    @Override
    public void put(String key, Object value, Duration ttl) {
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("ttl debe ser positivo");
        }
        try {
            redis.opsForValue().set(prefix + key, json.writeValueAsString(value), ttl);
        } catch (RuntimeException e) {
            failure("put", e);
        }
    }

    @Override
    public boolean evict(String key) {
        try {
            redis.delete(prefix + key);
            return true;
        } catch (RuntimeException e) {
            failure("evict", e);
            return false;
        }
    }

    @Override
    public boolean exists(String key) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(prefix + key));
        } catch (RuntimeException e) {
            failure("exists", e);
            return false;
        }
    }

    /** Solo el tipo de la excepción: el mensaje puede incluir la clave o el valor. */
    private void failure(String operation, RuntimeException e) {
        meters.counter("sanigest.cache.error", "operation", operation).increment();
        log.warn("Operación de caché fallida (se continúa sin caché): operation={}, error={}",
            operation, e.getClass().getSimpleName());
    }
}
