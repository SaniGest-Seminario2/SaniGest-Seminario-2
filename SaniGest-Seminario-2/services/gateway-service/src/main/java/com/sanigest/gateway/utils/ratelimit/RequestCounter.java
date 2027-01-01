package com.sanigest.gateway.utils.ratelimit;

import java.time.Duration;

import reactor.core.publisher.Mono;

/** Fixed window counter: it adds a request to {@code key} and returns the current window's total. */
public interface RequestCounter {

    /** The key already identifies the window; {@code ttl} only guarantees that the counter expires. */
    Mono<Long> increment(String key, Duration ttl);
}
