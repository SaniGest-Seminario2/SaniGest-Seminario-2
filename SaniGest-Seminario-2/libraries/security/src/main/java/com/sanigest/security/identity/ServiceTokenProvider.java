package com.sanigest.security.identity;

import com.nimbusds.jose.util.JSONObjectUtils;

import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Obtains and renews this service's client credentials access token.
 * <ul>
 *   <li><b>Cache</b>: the token is reused until {@code exp - refreshSkew}.</li>
 *   <li><b>Concurrent renewal</b>: a single thread requests the new token (single-flight); the others wait and use
 *       the result, with no storm of requests to the endpoint.</li>
 *   <li><b>Fails closed</b>: if the renewal fails and the previous token already expired (or there is none), it throws
 *       {@link ServiceTokenException} and the gRPC call is not sent. If it fails within the margin and the previous
 *       token
 *       is still valid, it keeps being used until its real {@code exp}: nothing Keycloak did not issue is
 *       accepted.</li>
 * </ul>
 * It never logs the secret or the token. Client authentication with {@code client_secret_basic}.
 */
public final class ServiceTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenProvider.class);
    /** Minimum validity margin to keep using the previous token when the renewal fails. */
    private static final Duration MIN_REMAINING = Duration.ofSeconds(5);

    private final ServiceClientProperties properties;
    private final HttpClient http;
    private final Clock clock;
    private final ReentrantLock refreshLock = new ReentrantLock();
    private volatile CachedToken current;

    public ServiceTokenProvider(ServiceClientProperties properties, HttpClient http, Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.http = Objects.requireNonNull(http, "http");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public static ServiceTokenProvider create(ServiceClientProperties properties) {
        return new ServiceTokenProvider(properties,
            HttpClient.newBuilder().connectTimeout(properties.timeout()).followRedirects(HttpClient.Redirect.NEVER)
                .build(), Clock.systemUTC());
    }

    /** Valid token (without the {@code Bearer} prefix). */
    public String getToken() {
        CachedToken cached = current;
        if (cached != null && cached.freshAt(clock.instant(), properties.refreshSkew())) {
            return cached.value();
        }
        refreshLock.lock();
        try {
            cached = current;
            Instant now = clock.instant();
            if (cached != null && cached.freshAt(now, properties.refreshSkew())) {
                return cached.value(); // another thread renewed it while waiting
            }
            try {
                current = requestToken();
                return current.value();
            } catch (ServiceTokenException exception) {
                if (cached != null && cached.freshAt(now, MIN_REMAINING)) {
                    log.warn("Could not renew the service token; the current one is used until it expires: clientId={}",
                        properties.clientId());
                    return cached.value();
                }
                throw exception;
            }
        } finally {
            refreshLock.unlock();
        }
    }

    private CachedToken requestToken() {
        String credentials = Base64.getEncoder().encodeToString(
            (encodeForm(properties.clientId()) + ":" + encodeForm(properties.clientSecret()))
            .getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(properties.tokenUri())
            .timeout(properties.timeout())
            .header("Authorization", "Basic " + credentials)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials"))
            .build();
        Instant requestedAt = clock.instant();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException exception) {
            throw failure("The token endpoint did not respond", exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw failure("Token request interrupted", exception);
        }
        if (response.statusCode() != 200) {
            // Only the HTTP code: Keycloak's error body is not logged.
            throw failure("The token endpoint answered " + response.statusCode(), null);
        }
        try {
            Map<String, Object> body = JSONObjectUtils.parse(response.body());
            Object token = body.get("access_token");
            Object type = body.get("token_type");
            Object expiresIn = body.get("expires_in");
            if (!(token instanceof String value) || value.isBlank() || !"bearer".equalsIgnoreCase(String.valueOf(type))
                    || !(expiresIn instanceof Number seconds) || seconds.longValue() <= 0) {
                throw failure("Invalid token response", null);
            }
            log.info("Service token obtained: clientId={}, expiresIn={}s", properties.clientId(), seconds.longValue());
            return new CachedToken(value, requestedAt.plusSeconds(seconds.longValue()));
        } catch (ParseException exception) {
            throw failure("Invalid token response", exception);
        }
    }

    private ServiceTokenException failure(String message, Throwable cause) {
        log.warn("Could not obtain the service token: clientId={}, reason={}", properties.clientId(), message);
        return cause == null ? new ServiceTokenException(message) : new ServiceTokenException(message, cause);
    }

    private static String encodeForm(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private record CachedToken(String value, Instant expiresAt) {
        boolean freshAt(Instant now, Duration margin) {
            return now.isBefore(expiresAt.minus(margin));
        }

        @Override
        public String toString() {
            return "CachedToken[expiresAt=" + expiresAt + "]";
        }
    }
}
