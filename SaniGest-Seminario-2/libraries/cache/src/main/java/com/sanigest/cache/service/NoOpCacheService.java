package com.sanigest.cache.service;

import java.time.Duration;
import java.util.Optional;

/** Disabled cache: everything is a cache miss and invalidation is always considered confirmed. */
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
