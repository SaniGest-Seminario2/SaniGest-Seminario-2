package com.sanigest.cache.service;

import com.sanigest.cache.config.properties.CacheProperties;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import tools.jackson.databind.json.JsonMapper;

/**
 * Implementation on Redis (Lettuce). The command timeout ({@code spring.data.redis.timeout}) bounds each
 * operation: it is what keeps a slow or down Redis from holding up the request.
 * After a failure, reads and writes skip Redis for {@link #PAUSE}: a Redis that hangs would otherwise add that timeout to every
 * operation of every request. {@link #evict} always tries.
 * <p>
 * Values are stored as JSON. An unreadable value (the record's schema changed) is treated as a cache miss and
 * deleted, so that the next write replaces it.
 */
public class RedisCacheService implements CacheService {

    private static final Logger log = LoggerFactory.getLogger(RedisCacheService.class);

    static final Duration PAUSE = Duration.ofSeconds(5);

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final String prefix;
    private final Counter hits;
    private final Counter misses;
    private final MeterRegistry meters;
    /** {@link System#nanoTime} until which Redis is not used; empty if it answers. */
    private volatile OptionalLong pausedUntil = OptionalLong.empty();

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
        if (isPaused()) return Optional.empty();
        String raw;
        try {
            raw = redis.opsForValue().get(prefix + key);
        } catch (RuntimeException exception) {
            pauseAfterFailure("get", exception);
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
        } catch (RuntimeException exception) {
            logFailure("deserialize", exception);
            evict(key);
            return Optional.empty();
        }
    }

    @Override
    public void put(String key, Object value, Duration ttl) {
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        if (isPaused()) return;
        String raw;
        try {
            raw = json.writeValueAsString(value);
        } catch (RuntimeException exception) {
            logFailure("serialize", exception);
            return;
        }
        try {
            redis.opsForValue().set(prefix + key, raw, ttl);
        } catch (RuntimeException exception) {
            pauseAfterFailure("put", exception);
        }
    }

    @Override
    public boolean evict(String key) {
        try {
            redis.delete(prefix + key);
            return true;
        } catch (RuntimeException exception) {
            pauseAfterFailure("evict", exception);
            return false;
        }
    }

    @Override
    public boolean exists(String key) {
        if (isPaused()) return false;
        try {
            return Boolean.TRUE.equals(redis.hasKey(prefix + key));
        } catch (RuntimeException exception) {
            pauseAfterFailure("exists", exception);
            return false;
        }
    }

    private boolean isPaused() {
        var until = pausedUntil;
        return until.isPresent() && System.nanoTime() - until.getAsLong() < 0;
    }

    private void pauseAfterFailure(String operation, RuntimeException exception) {
        pausedUntil = OptionalLong.of(System.nanoTime() + PAUSE.toNanos());
        logFailure(operation, exception);
    }

    /** Only the exception type: the message may include the key or the value. */
    private void logFailure(String operation, RuntimeException exception) {
        meters.counter("sanigest.cache.error", "operation", operation).increment();
        log.warn("Cache operation failed (continuing without cache): operation={}, error={}",
            operation, exception.getClass().getSimpleName());
    }
}
