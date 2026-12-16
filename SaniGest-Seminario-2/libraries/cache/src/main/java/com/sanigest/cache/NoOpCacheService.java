package com.sanigest.cache;

import java.time.Duration;
import java.util.Optional;

/** Caché deshabilitada: todo es un fallo de caché y la invalidación siempre se considera confirmada. */
public final class NoOpCacheService implements CacheService {

    @Override
    public <T> Optional<T> get(String key, Class<T> type) {
        return Optional.empty();
    }

    @Override
    public void put(String key, Object value, Duration ttl) {
    }

    @Override
    public boolean evict(String key) {
        return true;
    }

    @Override
    public boolean exists(String key) {
        return false;
    }
}
