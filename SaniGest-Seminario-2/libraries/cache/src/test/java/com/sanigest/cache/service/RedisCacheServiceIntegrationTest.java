package com.sanigest.cache.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sanigest.cache.config.properties.CacheProperties;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class RedisCacheServiceIntegrationTest {

    record Sample(UUID id, String name) {
    }

    @SuppressWarnings("resource") // Testcontainers closes the container when the class finishes.
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate template;
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @BeforeAll
    static void connect() {
        factory = connectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        template = new StringRedisTemplate(factory);
    }

    @AfterAll
    static void close() {
        factory.destroy();
    }

    private RedisCacheService cache() {
        return new RedisCacheService(template, JsonMapper.builder().build(), new CacheProperties(true, "test"),
            meters);
    }

    @Test
    void storesReadsAndDeletesWithPrefixAndTtl() {
        var cache = cache();
        var value = new Sample(UUID.randomUUID(), "uno");

        cache.put("k1", value, Duration.ofMinutes(1));

        assertThat(cache.get("k1", Sample.class)).contains(value);
        assertThat(cache.exists("k1")).isTrue();
        assertThat(template.getExpire("test:k1")).isBetween(1L, 60L);
        assertThat(cache.evict("k1")).isTrue();
        assertThat(cache.get("k1", Sample.class)).isEmpty();
        assertThat(meters.counter("sanigest.cache.get", "outcome", "hit").count()).isEqualTo(1);
        assertThat(meters.counter("sanigest.cache.get", "outcome", "miss").count()).isEqualTo(1);
    }

    @Test
    void unreadableValueIsACacheMissAndIsDeleted() {
        template.opsForValue().set("test:corrupto", "{no-json");

        assertThat(cache().get("corrupto", Sample.class)).isEmpty();
        assertThat(template.hasKey("test:corrupto")).isFalse();
    }

    @Test
    void requiresAPositiveTtl() {
        assertThatThrownBy(() -> cache().put("k", "v", Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void redisDownFailsOpenWithoutBlocking() {
        // Port without a server: every operation must end at the command timeout without throwing.
        var down = connectionFactory("127.0.0.1", 1);
        try {
            var cache = new RedisCacheService(new StringRedisTemplate(down), JsonMapper.builder().build(),
                new CacheProperties(true, "test"), meters);
            long start = System.nanoTime();

            assertThat(cache.get("k", Sample.class)).isEmpty();
            cache.put("k", "v", Duration.ofMinutes(1));
            assertThat(cache.exists("k")).isFalse();
            assertThat(cache.evict("k")).isFalse();

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
            assertThat(meters.find("sanigest.cache.error").counters()).isNotEmpty();
        } finally {
            down.destroy();
        }
    }

    /** Only the first operation waits for the timeout. */
    @Test
    void afterAFailureReadsAndWritesDoNotTouchRedisForAWhile() {
        var down = connectionFactory("127.0.0.1", 1);
        try {
            var cache = new RedisCacheService(new StringRedisTemplate(down), JsonMapper.builder().build(),
                new CacheProperties(true, "test"), meters);
            for (int i = 0; i < 50; i++) {
                assertThat(cache.get("k", Sample.class)).isEmpty();
                cache.put("k", "v", Duration.ofMinutes(1));
                assertThat(cache.exists("k")).isFalse();
            }
            assertThat(meters.find("sanigest.cache.error").counters()).singleElement()
                .satisfies(errors -> assertThat(errors.count()).isEqualTo(1));

            assertThat(cache.evict("k")).isFalse();
            assertThat(meters.counter("sanigest.cache.error", "operation", "evict").count()).isEqualTo(1);
        } finally {
            down.destroy();
        }
    }

    private static LettuceConnectionFactory connectionFactory(String host, int port) {
        var client = LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(300)).build();
        var connectionFactory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port), client);
        connectionFactory.afterPropertiesSet();
        connectionFactory.start();
        return connectionFactory;
    }
}
