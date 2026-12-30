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
 * Implementation on Redis (Lettuce). The command timeout ({@code spring.data.redis.timeout}) bounds each
 * operation: it is what keeps a slow or down Redis from holding up the request.
 * <p>
 * Values are stored as JSON. An unreadable value (the record's schema changed) is treated as a cache miss and
 * deleted, so that the next write replaces it.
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

    /** Only the exception type: the message may include the key or the value. */
    private void failure(String operation, RuntimeException e) {
        meters.counter("sanigest.cache.error", "operation", operation).increment();
        log.warn("Operación de caché fallida (se continúa sin caché): operation={}, error={}",
            operation, e.getClass().getSimpleName());
    }
}
