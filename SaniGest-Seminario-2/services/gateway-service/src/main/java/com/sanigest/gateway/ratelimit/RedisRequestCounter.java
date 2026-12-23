package com.sanigest.gateway.ratelimit;

import java.time.Duration;
import java.util.List;

import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import reactor.core.publisher.Mono;

/** INCR + PEXPIRE en un script atómico: un contador nunca queda sin expiración aunque el proceso caiga a mitad. */
public class RedisRequestCounter implements RequestCounter {

    private static final RedisScript<Long> INCREMENT = RedisScript.of("""
        local count = redis.call('INCR', KEYS[1])
        if count == 1 then
          redis.call('PEXPIRE', KEYS[1], ARGV[1])
        end
        return count
        """, Long.class);

    private final ReactiveStringRedisTemplate redis;

    public RedisRequestCounter(ReactiveStringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Mono<Long> increment(String key, Duration ttl) {
        return redis.execute(INCREMENT, List.of(key), List.of(Long.toString(ttl.toMillis()))).next();
    }
}
