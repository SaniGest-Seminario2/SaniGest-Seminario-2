package com.sanigest.gateway.utils.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class RedisRequestCounterIntegrationTest {

    @SuppressWarnings("resource") // Testcontainers closes the container when the class finishes.
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    static LettuceConnectionFactory factory;
    static ReactiveStringRedisTemplate redis;

    @BeforeAll
    static void connect() {
        factory = new LettuceConnectionFactory(
            new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
        factory.afterPropertiesSet();
        factory.start();
        redis = new ReactiveStringRedisTemplate(factory);
    }

    @AfterAll
    static void close() {
        factory.destroy();
    }

    @Test
    void countsAndLeavesTheKeyWithExpiry() {
        var limiter = new RedisRequestCounter(redis);
        String key = "test:" + UUID.randomUUID();

        assertThat(limiter.increment(key, Duration.ofSeconds(30)).block()).isEqualTo(1);
        assertThat(limiter.increment(key, Duration.ofSeconds(30)).block()).isEqualTo(2);

        Duration ttl = redis.getExpire(key).block();
        assertThat(ttl).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(30));
    }
}
