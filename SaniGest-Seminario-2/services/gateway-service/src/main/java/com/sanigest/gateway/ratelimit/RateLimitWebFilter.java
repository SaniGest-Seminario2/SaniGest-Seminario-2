package com.sanigest.gateway.ratelimit;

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
 * Límite de solicitudes por usuario. Corre después de la cadena de seguridad, así que solo cuenta solicitudes con un
 * token ya validado: las anónimas (health, preflight CORS) pasan sin tocar Redis, y un token inválido recibe 401 sin
 * gastar cupo de nadie.
 * <p>
 * Dos contadores por usuario y ventana fija: uno para todas las solicitudes y otro solo para escrituras. Superar
 * cualquiera devuelve 429 con {@code Retry-After} (segundos hasta que empieza la ventana siguiente).
 * <p>
 * <b>Fail-open</b>: si Redis falla o tarda más que {@code timeout}, la solicitud sigue. Es una protección contra
 * abuso, no una regla de negocio, y una caída de Redis no debe tumbar el gateway. Cada fallo suma
 * {@code gateway.rate_limit.errors}.
 * <p>
 * La clave guarda el SHA-256 del {@code sub}, no el identificador en claro.
 */
public class RateLimitWebFilter implements WebFilter, Ordered {

    /** Después de {@code WebFilterChainProxy} de Spring Security (orden -100). */
    public static final int ORDER = 0;

    static final String MESSAGE = "Demasiadas solicitudes. Intenta de nuevo en unos segundos";

    private static final Logger log = LoggerFactory.getLogger(RateLimitWebFilter.class);
    private static final Set<HttpMethod> WRITES = Set.of(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH,
        HttpMethod.DELETE);

    private final RequestCounter limiter;
    private final RateLimitProperties properties;
    private final JsonMapper json;
    private final Clock clock;
    private final Counter errors;
    private final Counter rejected;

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
            .filter(p -> p instanceof Authentication a && a.isAuthenticated() && p.getName() != null)
            .flatMap(p -> check(exchange, p.getName()))
            .defaultIfEmpty(Long.MIN_VALUE)
            .flatMap(retryAfter -> retryAfter == Long.MIN_VALUE ? chain.filter(exchange)
                : tooManyRequests(exchange, retryAfter));
    }

    /** @return segundos de espera si se superó el límite; vacío si la solicitud puede seguir */
    private Mono<Long> check(ServerWebExchange exchange, String subject) {
        long windowMillis = properties.window().toMillis();
        long now = clock.millis();
        long window = now / windowMillis;
        long retryAfter = Math.max(1, Duration.ofMillis((window + 1) * windowMillis - now).toSeconds());
        // TTL algo mayor que la ventana: la clave incluye el número de ventana, así que no hay solapamiento.
        Duration ttl = properties.window().plusSeconds(5);
        String base = "gateway:rl:" + hash(subject) + ":" + window;
        boolean write = WRITES.contains(exchange.getRequest().getMethod());

        Mono<Boolean> overAll = limiter.increment(base + ":all", ttl).map(c -> c > properties.requests());
        Mono<Boolean> over = !write ? overAll
            : Mono.zip(overAll, limiter.increment(base + ":write", ttl).map(c -> c > properties.writes()),
                (a, b) -> a || b);

        return over
            .timeout(properties.timeout())
            .onErrorResume(e -> {
                errors.increment();
                log.debug("Rate limit sin Redis, la solicitud sigue: {}", e.toString());
                return Mono.just(false);
            })
            .filter(Boolean::booleanValue)
            .map(x -> retryAfter);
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
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
