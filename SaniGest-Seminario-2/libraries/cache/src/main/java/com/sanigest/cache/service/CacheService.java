package com.sanigest.cache.service;

import com.sanigest.cache.utils.CacheKeys;

import java.time.Duration;
import java.util.Optional;

/**
 * Distributed cache for optimization only: no business data lives solely here.
 * <p>
 * Reads and writes fail "open": if Redis does not answer within the timeout, {@link #get} returns empty and
 * {@link #put} does nothing, and the caller queries the real source. That way a Redis outage degrades latency,
 * never availability.
 * <p>
 * {@link #evict} is different: it returns whether the invalidation was confirmed, because an invalidation lost in
 * silence leaves stale data (for example, a revoked permission that still applies). The TTL bounds that risk in the
 * worst case.
 * <p>
 * Keys must not contain personal data (emails, tokens): use IDs or {@link CacheKeys#hash}.
 */
public interface CacheService {

    <T> Optional<T> get(String key, Class<T> type);

    /** The TTL is required: there are no entries without expiry. */
    void put(String key, Object value, Duration ttl);

    /** @return {@code true} if Redis confirmed the deletion (whether or not the key exists); {@code false} if it failed */
    boolean evict(String key);

    boolean exists(String key);
}
