package com.sanigest.security.identity;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Acquisition, caching and renewal of the client credentials token against a local token endpoint. */
class ServiceTokenProviderTest {

    private static final String SECRET = "s3cr3t:con&caracteres";

    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<String> lastAuthorization = new AtomicReference<>();
    private final AtomicReference<String> lastForm = new AtomicReference<>();
    private final AtomicInteger delayMillis = new AtomicInteger();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-15T12:00:00Z"));
    private HttpServer server;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/token", exchange -> {
            int requestNumber = requests.incrementAndGet();
            lastAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastForm.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(delayMillis.get());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            String response = body.get() != null ? body.get()
                : "{\"access_token\":\"token-" + requestNumber + "\",\"token_type\":\"Bearer\",\"expires_in\":300}";
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void obtainsATokenWithClientSecretBasicAndCachesIt() {
        var provider = provider();

        assertEquals("token-1", provider.getToken());
        assertEquals("token-1", provider.getToken());

        assertEquals(1, requests.get());
        assertEquals("grant_type=client_credentials", lastForm.get());
        String decoded = new String(Base64.getDecoder().decode(lastAuthorization.get().substring("Basic ".length())),
            StandardCharsets.UTF_8);
        assertEquals("sanigest-gateway-service:s3cr3t%3Acon%26caracteres", decoded, "RFC 6749 §2.3.1: form-urlencoded");
    }

    @Test
    void renewsBeforeExpirationUsingTheConfiguredSkew() {
        var provider = provider();
        assertEquals("token-1", provider.getToken());

        clock.advance(Duration.ofSeconds(239));
        assertEquals("token-1", provider.getToken(), "Still outside the 60 s margin");
        clock.advance(Duration.ofSeconds(2));
        assertEquals("token-2", provider.getToken(), "Inside the margin: it is renewed");
        assertEquals(2, requests.get());
    }

    @Test
    void concurrentRenewalsIssueASingleRequest() throws Exception {
        var provider = provider();
        delayMillis.set(300);
        int threads = 16;
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return provider.getToken();
                }));
            }
            start.countDown();
            for (var result : results) {
                assertEquals("token-1", result.get(10, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, requests.get(), "Single-flight: only one request to the token endpoint");
    }

    @Test
    void rejectedCredentialsFailClosedWithoutExposingTheSecret() {
        status.set(401);
        body.set("{\"error\":\"unauthorized_client\",\"error_description\":\"Invalid client secret\"}");

        var exception = assertThrows(ServiceTokenException.class, () -> provider().getToken());

        assertTrue(exception.getMessage().contains("401"));
        assertFalse(exception.getMessage().contains(SECRET));
        assertFalse(exception.getMessage().contains("Invalid client"), "The error body is not propagated");
    }

    @Test
    void renewalFailureKeepsTheStillValidTokenAndFailsClosedOnceItExpires() {
        var provider = provider();
        assertEquals("token-1", provider.getToken());

        status.set(503);
        clock.advance(Duration.ofSeconds(250)); // within the renewal margin, token still valid
        assertEquals("token-1", provider.getToken());

        clock.advance(Duration.ofSeconds(48)); // 2 s before exp: no longer used
        assertThrows(ServiceTokenException.class, provider::getToken);

        status.set(200);
        assertTrue(provider.getToken().startsWith("token-"), "It recovers when the endpoint comes back");
    }

    @Test
    void malformedResponsesAreRejected() {
        for (String invalid : List.of("no-json", "{\"token_type\":\"Bearer\",\"expires_in\":300}",
                "{\"access_token\":\"t\",\"token_type\":\"DPoP\",\"expires_in\":300}",
                "{\"access_token\":\"t\",\"token_type\":\"Bearer\",\"expires_in\":0}",
                "{\"access_token\":\"\",\"token_type\":\"Bearer\",\"expires_in\":300}")) {
            body.set(invalid);
            assertThrows(ServiceTokenException.class, () -> provider().getToken(), invalid);
        }
    }

    @Test
    void anUnreachableEndpointFailsClosedWithinTheTimeout() {
        var properties = new ServiceClientProperties("sanigest-gateway-service", SECRET,
            URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/token"), Duration.ofSeconds(60),
            Duration.ofMillis(200));
        delayMillis.set(2_000);
        long started = System.nanoTime();
        assertThrows(ServiceTokenException.class, () -> ServiceTokenProvider.create(properties).getToken());
        assertTrue(Duration.ofNanos(System.nanoTime() - started).toMillis() < 1_500);
    }

    @Test
    void propertiesNeverExposeTheSecretAndRequireIt() {
        var properties = properties();
        assertFalse(properties.toString().contains(SECRET));
        assertThrows(IllegalArgumentException.class, () -> new ServiceClientProperties("c", " ",
            URI.create("http://localhost/token"), Duration.ofSeconds(60), Duration.ofSeconds(5)));
        assertThrows(IllegalArgumentException.class, () -> new ServiceClientProperties("c", "s",
            URI.create("ftp://localhost/token"), Duration.ofSeconds(60), Duration.ofSeconds(5)));
    }

    private ServiceClientProperties properties() {
        return new ServiceClientProperties("sanigest-gateway-service", SECRET,
            URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/token"), Duration.ofSeconds(60),
            Duration.ofSeconds(5));
    }

    private ServiceTokenProvider provider() {
        return new ServiceTokenProvider(properties(), java.net.http.HttpClient.newHttpClient(), clock);
    }

    static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant now) { this.now = now; }

        void advance(Duration duration) { now = now.plus(duration); }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        @Override public Clock withZone(ZoneId zone) { return this; }

        @Override public Instant instant() { return now; }
    }
}
