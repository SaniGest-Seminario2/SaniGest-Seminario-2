package com.sanigest.gateway.filter;

import com.sanigest.gateway.config.properties.RateLimitProperties;
import com.sanigest.gateway.utils.ratelimit.RequestCounter;
import com.sanigest.http.response.ApiResponse;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * Request limit per user. It runs after the security chain, so it only counts requests with an already validated
 * token: anonymous ones (health, CORS preflight) pass without touching Redis, and an invalid token gets 401 without
 * spending anyone's quota.
 * <p>
 * Two counters per user and fixed window: one for all the requests and another only for writes. Exceeding either
 * returns 429 with {@code Retry-After} (seconds until the next window starts).
 * <p>
 * <b>Fail-open</b>: if Redis fails or takes longer than {@code timeout}, the request goes on. It is a protection
 * against abuse, not a business rule, and Redis being down must not take down the gateway. Each failure adds to
 * {@code gateway.rate_limit.errors}. After {@link #FAILURES} in a row Redis is not asked for {@link #PAUSE}, so that a hung one
 * does not add the timeout to every request.
 * <p>
 * The key stores the SHA-256 of the {@code sub}, not the identifier in clear text.
 */
public class RateLimitWebFilter implements WebFilter, Ordered {

    /** After Spring Security's {@code WebFilterChainProxy} (order -100). */
    public static final int ORDER = 0;

    static final int FAILURES = 3;
    static final Duration PAUSE = Duration.ofSeconds(5);

    static final String MESSAGE = "rateLimited";

    private static final Logger log = LoggerFactory.getLogger(RateLimitWebFilter.class);
    private static final Set<HttpMethod> WRITES = Set.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH,
        HttpMethod.DELETE);

    private final RequestCounter limiter;
    private final RateLimitProperties properties;
    private final JsonMapper json;
    private final Clock clock;
    private final Counter errors;
    private final Counter rejected;
    private final AtomicInteger failures = new AtomicInteger();
    private volatile long pausedUntil;

    public RateLimitWebFilter(RequestCounter limiter, RateLimitProperties properties, JsonMapper json, Clock clock,
            MeterRegistry meters) {
        this.limiter = limiter;
        this.properties = properties;
        this.json = json;
        this.clock = clock;
        this.errors = meters.counter("gateway.rate_limit.errors");
        this.rejected = meters.counter("gateway.rate_limit.rejected");
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        return exchange.getPrincipal()
            .filter(principal -> principal instanceof Authentication authentication && authentication.isAuthenticated()
                && principal.getName() != null)
            .flatMap(principal -> check(exchange, principal.getName()))
            .defaultIfEmpty(Long.MIN_VALUE)
            .flatMap(retryAfter -> retryAfter == Long.MIN_VALUE ? chain.filter(exchange)
                : tooManyRequests(exchange, retryAfter));
    }

    /** @return seconds to wait if the limit was exceeded; empty if the request can go on */
    private Mono<Long> check(ServerWebExchange exchange, String subject) {
        long windowMillis = properties.window().toMillis();
        long now = clock.millis();
        if (now < pausedUntil) return Mono.empty();
        long window = now / windowMillis;
        long retryAfter = Math.max(1, Duration.ofMillis((window + 1) * windowMillis - now).toSeconds());
        // TTL somewhat longer than the window: the key includes the window's number, so there is no overlap.
        Duration ttl = properties.window().plusSeconds(5);
        String base = "gateway:rl:" + hash(subject) + ":" + window;
        boolean write = WRITES.contains(exchange.getRequest().getMethod());

        Mono<Boolean> overAll = limiter.increment(base + ":all", ttl).map(count -> count > properties.requests());
        Mono<Boolean> over = !write ? overAll
            : Mono.zip(overAll, limiter.increment(base + ":write", ttl).map(count -> count > properties.writes()),
                (left, right) -> left || right);

        return over
            .timeout(properties.timeout())
            .doOnNext(answered -> failures.set(0))
            .onErrorResume(throwable -> {
                errors.increment();
                if (failures.incrementAndGet() >= FAILURES) {
                    failures.set(0);
                    pausedUntil = clock.millis() + PAUSE.toMillis();
                }
                log.debug("Rate limit without Redis, the request goes on: {}", throwable.toString());
                return Mono.just(false);
            })
            .filter(Boolean::booleanValue)
            .map(exceeded -> retryAfter);
    }

    private Mono<Void> tooManyRequests(ServerWebExchange exchange, long retryAfter) {
        rejected.increment();
        var response = exchange.getResponse();
        response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        response.getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] body = json.writeValueAsString(ApiResponse.error(MESSAGE, null)).getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 no disponible", exception);
        }
    }
}
