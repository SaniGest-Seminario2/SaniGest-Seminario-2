package com.sanigest.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import com.sanigest.gateway.config.properties.RateLimitProperties;
import com.sanigest.gateway.utils.ratelimit.RequestCounter;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;

import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

class RateLimitWebFilterTest {

    /** 10 s into the 1-min window that starts at minute 1000. */
    static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(1000 * 60_000L + 10_000), ZoneOffset.UTC);

    static class FakeLimiter implements RequestCounter {
        final Map<String, Long> counts = new HashMap<>();
        final List<Duration> ttls = new ArrayList<>();
        RuntimeException failure;
        Duration delay;

        @Override
        public Mono<Long> increment(String key, Duration ttl) {
            if (failure != null) return Mono.error(failure);
            ttls.add(ttl);
            Mono<Long> result = Mono.fromSupplier(() -> counts.merge(key, 1L, Long::sum));
            return delay == null ? result : result.delayElement(delay);
        }
    }

    final FakeLimiter limiter = new FakeLimiter();
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    final AtomicInteger passed = new AtomicInteger();
    final WebFilterChain chain = exchange -> {
        passed.incrementAndGet();
        return Mono.empty();
    };

    RateLimitWebFilter filter(int requests, int writes) {
        return new RateLimitWebFilter(limiter,
            new RateLimitProperties(true, requests, writes, Duration.ofMinutes(1), Duration.ofMillis(200)),
            JsonMapper.builder().build(), CLOCK, meters);
    }

    static ServerWebExchange request(MockServerHttpRequest.BaseBuilder<?> request, String user) {
        ServerWebExchange exchange = MockServerWebExchange.from(request);
        return user == null ? exchange
            : exchange.mutate().principal(Mono.just(new TestingAuthenticationToken(user, null, "ROLE_USER"))).build();
    }

    static ServerWebExchange get(String user) {
        return request(MockServerHttpRequest.get("/companies/1/invoices"), user);
    }

    static ServerWebExchange post(String user) {
        return request(MockServerHttpRequest.post("/companies/1/invoices"), user);
    }

    @Test
    void allowsUpToTheLimitAndThenAnswers429WithRetryAfter() {
        var filter = filter(2, 10);
        filter.filter(get("ana"), chain).block();
        filter.filter(get("ana"), chain).block();
        var third = get("ana");
        filter.filter(third, chain).block();

        assertThat(passed).hasValue(2);
        var response = (org.springframework.mock.http.server.reactive.MockServerHttpResponse) third.getResponse();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("50");
        assertThat(response.getBodyAsString().block()).contains(RateLimitWebFilter.MESSAGE, "\"code\":\"rateLimited\"");
        assertThat(meters.counter("gateway.rate_limit.rejected").count()).isEqualTo(1);
    }

    @Test
    void eachUserHasTheirOwnQuota() {
        var filter = filter(1, 10);
        filter.filter(get("ana"), chain).block();
        filter.filter(get("luis"), chain).block();

        assertThat(passed).hasValue(2);
    }

    @Test
    void writesHaveASeparateLimitAndCountTowardsTheTotal() {
        var filter = filter(10, 1);
        filter.filter(post("ana"), chain).block();
        filter.filter(post("ana"), chain).block();
        filter.filter(get("ana"), chain).block();

        assertThat(passed).hasValue(2);
        assertThat(limiter.counts.entrySet()).anySatisfy(entry -> {
            assertThat(entry.getKey()).endsWith(":all");
            assertThat(entry.getValue()).isEqualTo(3);
        });
    }

    @Test
    void theKeyDoesNotContainThePlainSubjectAndIncludesTheWindow() {
        filter(10, 10).filter(get("ana@example.com"), chain).block();

        assertThat(limiter.counts.keySet()).singleElement().satisfies(key -> {
            assertThat(key).doesNotContain("ana").startsWith("gateway:rl:").endsWith(":1000:all");
        });
        assertThat(limiter.ttls).allSatisfy(ttl -> assertThat(ttl).isGreaterThan(Duration.ofMinutes(1)));
    }

    @Test
    void withoutAnAuthenticatedUserItNeitherCountsNorTouchesRedis() {
        filter(1, 1).filter(get(null), chain).block();
        filter(1, 1).filter(get(null), chain).block();

        assertThat(passed).hasValue(2);
        assertThat(limiter.counts).isEmpty();
    }

    @Test
    void ifRedisFailsTheRequestGoesOn() {
        limiter.failure = new IllegalStateException("redis down");
        filter(1, 1).filter(post("ana"), chain).block();

        assertThat(passed).hasValue(1);
        assertThat(meters.counter("gateway.rate_limit.errors").count()).isEqualTo(1);
    }

    @Test
    void afterSeveralFailuresRedisIsNotAskedForAWhile() {
        var now = new java.util.concurrent.atomic.AtomicLong(CLOCK.millis());
        var clock = org.mockito.Mockito.mock(Clock.class);
        org.mockito.Mockito.when(clock.millis()).thenAnswer(call -> now.get());
        var filter = new RateLimitWebFilter(limiter, new RateLimitProperties(true, 1, 1, Duration.ofMinutes(1), Duration.ofMillis(200)),
            JsonMapper.builder().build(), clock, meters);
        limiter.failure = new IllegalStateException("redis down");
        for (int i = 0; i < 10; i++) filter.filter(get("ana"), chain).block();
        assertThat(passed).hasValue(10);
        assertThat(meters.counter("gateway.rate_limit.errors").count()).isEqualTo(RateLimitWebFilter.FAILURES);

        limiter.failure = null;
        filter.filter(get("ana"), chain).block();
        assertThat(limiter.counts).isEmpty();
        now.addAndGet(RateLimitWebFilter.PAUSE.toMillis());
        for (int i = 0; i < 2; i++) filter.filter(get("ana"), chain).block();
        assertThat(passed).hasValue(12);
    }

    @Test
    void ifRedisTakesLongerThanTheTimeoutTheRequestGoesOn() {
        limiter.delay = Duration.ofSeconds(2);
        filter(1, 1).filter(get("ana"), chain).block(Duration.ofSeconds(5));

        assertThat(passed).hasValue(1);
        assertThat(meters.counter("gateway.rate_limit.errors").count()).isEqualTo(1);
    }
}
