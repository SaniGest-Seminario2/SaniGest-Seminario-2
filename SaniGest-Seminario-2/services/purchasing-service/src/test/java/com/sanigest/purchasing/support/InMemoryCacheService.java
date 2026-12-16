package com.sanigest.purchasing.support;

import com.sanigest.cache.CacheService;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Doble de {@link CacheService} para pruebas unitarias; ignora el TTL pero lo registra. */
public class InMemoryCacheService implements CacheService {

    public final Map<String, Object> values = new ConcurrentHashMap<>();
    public final Map<String, Duration> ttls = new ConcurrentHashMap<>();

    @Override
    public <T> Optional<T> get(String key, Class<T> type) {
        return Optional.ofNullable(values.get(key)).filter(type::isInstance).map(type::cast);
    }

    @Override
    public void put(String key, Object value, Duration ttl) {
        values.put(key, value);
        ttls.put(key, ttl);
    }

    @Override
    public boolean evict(String key) {
        values.remove(key);
        return true;
    }

    @Override
    public boolean exists(String key) {
        return values.containsKey(key);
    }
}
