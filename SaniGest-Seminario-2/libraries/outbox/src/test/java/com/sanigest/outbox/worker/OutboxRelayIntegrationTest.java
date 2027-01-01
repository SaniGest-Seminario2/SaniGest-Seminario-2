package com.sanigest.outbox.worker;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.annotation.JsonValue;
import com.sanigest.messaging.kafka.contract.DomainEvent;
import com.sanigest.messaging.kafka.contract.EventHandler;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.messaging.kafka.contract.Subscription;
import com.sanigest.outbox.config.properties.OutboxProperties;
import com.sanigest.outbox.dtos.ClaimedMessage;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.policy.OutboxRetryPolicy;
import com.sanigest.outbox.repository.OutboxRepository;
import com.sanigest.outbox.service.OutboxWriter;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.apache.kafka.common.errors.TopicAuthorizationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Concurrent claims, expired leases, timeouts and shutdown against a real PostgreSQL. The clock is controlled by the
 * test, so leases and waits expire without sleeping.
 */
@SpringBootTest(properties = {
    "spring.sql.init.mode=always",
    "spring.sql.init.schema-locations=classpath:db/sanigest-outbox.sql",
    "sanigest.outbox.enabled=false"
})
class OutboxRelayIntegrationTest {

    private static final Instant START = Instant.parse("2026-12-13T10:00:00Z");
    private static final Duration LEASE = Duration.ofMinutes(2);

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {
        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:17-alpine");
        }
    }

    record SampleEvent(UUID eventId) implements DomainEvent {
        @Override public String id() { return eventId.toString(); }
    }

    /** It is serialized as a JSON string, not as an object. */
    record TextEvent(UUID eventId) implements DomainEvent {
        @Override @JsonValue public String id() { return eventId.toString(); }
    }

    /** Answers each send with {@code reply}, which receives the eventId. */
    record FakeMessaging(Function<String, CompletableFuture<Void>> reply) implements MessagingService {
        @Override public CompletionStage<Void> publishSerialized(String topic, String key, String eventId, String json) {
            return reply.apply(eventId);
        }
        @Override public CompletionStage<Void> publish(String topic, DomainEvent event) { throw new UnsupportedOperationException(); }
        @Override public CompletionStage<Void> publish(String topic, String key, DomainEvent event) { throw new UnsupportedOperationException(); }
        @Override public <T extends DomainEvent> Subscription subscribe(String topic, Class<T> eventType,
            EventHandler<T> eventHandler) {
            throw new UnsupportedOperationException();
        }
        @Override public void close() {}
    }

    static class TestClock extends Clock {
        private volatile Instant now = START;
        void advance(Duration duration) { now = now.plus(duration); }
        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
    }

    @Autowired OutboxRepository repository;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationContext context;

    private final TestClock clock = new TestClock();
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private TransactionTemplate transactions;
    private OutboxWriter writer;

    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE outbox_events");
        transactions = new TransactionTemplate(transactionManager);
        writer = new OutboxWriter(repository, tools.jackson.databind.json.JsonMapper.builder().build(), clock);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    @Test
    void withThePublisherDisabledEventsAreOnlyRecorded() {
        assertEquals(1, context.getBeansOfType(OutboxWriter.class).size());
        assertTrue(context.getBeansOfType(OutboxRelay.class).isEmpty());
    }

    // --- Writer ---

    @Test
    void repeatedEventIdIsRejected() {
        UUID id = append();
        assertThrows(DuplicateKeyException.class,
            () -> transactions.executeWithoutResult(transaction -> writer.append(message(new SampleEvent(id), id))));
        assertEquals("PENDING", row(id).get("status"));
    }

    @Test
    void payloadMustBeAnObjectWithTheEventId() {
        UUID id = UUID.randomUUID();
        assertThrows(IllegalStateException.class,
            () -> transactions.executeWithoutResult(transaction -> writer.append(message(new TextEvent(id), id))));
        assertThrows(IllegalArgumentException.class, () -> message(new SampleEvent(UUID.randomUUID()), id));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class));
    }

    // --- Concurrent claims ---

    @Test
    void concurrentWorkersSkipLockedRowsInsteadOfWaiting() throws Exception {
        for (int i = 0; i < 4; i++) append();
        var lockedByA = new CountDownLatch(1);
        var releaseA = new CountDownLatch(1);
        var claimedByA = new AtomicReference<List<UUID>>();
        // Worker A claims two events and keeps its transaction, and therefore the locks, open.
        Future<?> workerA = pool.submit(() -> transactions.executeWithoutResult(status -> {
            claimedByA.set(claim("a", 2));
            lockedByA.countDown();
            await(releaseA);
        }));
        assertTrue(lockedByA.await(10, TimeUnit.SECONDS));

        List<UUID> claimedByB = pool.submit(() -> transactions.execute(transaction -> claim("b", 10)))
            .get(10, TimeUnit.SECONDS);
        releaseA.countDown();
        workerA.get(10, TimeUnit.SECONDS);

        assertEquals(2, claimedByA.get().size());
        assertEquals(2, claimedByB.size());
        assertTrue(java.util.Collections.disjoint(claimedByA.get(), claimedByB));
    }

    @Test
    void parallelWorkersClaimEachEventExactlyOnce() throws Exception {
        for (int i = 0; i < 40; i++) append();
        var startSignal = new CountDownLatch(1);
        List<Future<List<UUID>>> workers = new ArrayList<>();
        for (int attempt = 0; attempt < 4; attempt++) {
            String worker = "w" + attempt;
            workers.add(pool.submit(() -> {
                await(startSignal);
                List<UUID> mine = new ArrayList<>();
                List<UUID> batch;
                while (!(batch = transactions.execute(transaction -> claim(worker, 3))).isEmpty()) mine.addAll(batch);
                return mine;
            }));
        }
        startSignal.countDown();
        List<UUID> all = new ArrayList<>();
        for (var worker : workers) all.addAll(worker.get(30, TimeUnit.SECONDS));

        assertEquals(40, all.size());
        assertEquals(40, new HashSet<>(all).size());
    }

    // --- Exhausted attempts ---

    @Test
    void expiredLeaseOnTheLastAttemptEndsInFailedInsteadOfStayingClaimed() {
        UUID id = append();
        for (int attempt = 1; attempt <= 3; attempt++) {
            assertEquals(List.of(id), transactions.execute(transaction -> claim("crashed", 1)));
            clock.advance(LEASE); // the process dies: nobody records the result
        }

        assertEquals(0, relay(ignoredId -> done()).publishAvailableEvents());

        assertEquals("FAILED", row(id).get("status"));
        assertEquals("LEASE_EXPIRED_MAX_ATTEMPTS", row(id).get("last_error"));
        assertNull(row(id).get("claim_id"));
    }

    @Test
    void pendingEventOverALoweredMaximumEndsInFailed() {
        UUID id = append();
        jdbc.update("UPDATE outbox_events SET attempts = 5, last_error = 'PUBLISH_TIMEOUT' WHERE id = ?", id);

        assertEquals(0, relay(eventId -> done()).publishAvailableEvents());

        assertEquals("FAILED", row(id).get("status"));
        assertEquals("MAX_ATTEMPTS_EXCEEDED last=PUBLISH_TIMEOUT", row(id).get("last_error"));
    }

    // --- Publishing ---

    @Test
    void publishesWithoutAnOpenDatabaseTransaction() {
        UUID id = append();
        var observed = new AtomicReference<String>();
        relay(eventId -> {
            observed.set(TransactionSynchronizationManager.isActualTransactionActive() + " " + jdbc.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE state LIKE 'idle in transaction%'", Integer.class));
            return done();
        }).publishAvailableEvents();

        assertEquals("false 0", observed.get());
        assertEquals("PUBLISHED", row(id).get("status"));
    }

    @Test
    void ifTheResultIsNotRecordedTheEventIsPublishedAgainWithTheSameId() {
        UUID id = append();
        List<String> sent = new ArrayList<>();
        Function<String, CompletableFuture<Void>> confirm = eventId -> { sent.add(eventId); return done(); };
        var broken = new OutboxRepository(JdbcClient.create(jdbc)) {
            @Override public boolean markPublished(UUID eventId, UUID claimId, Instant now) {
                throw new DataAccessResourceFailureException("PostgreSQL down after Kafka's confirmation");
            }
        };
        relay(broken, properties(Duration.ofSeconds(5)), confirm).publishAvailableEvents();
        assertEquals("PROCESSING", row(id).get("status"));
        assertEquals(0, relay(confirm).publishAvailableEvents(), "the lease is still valid");

        clock.advance(LEASE);
        assertEquals(1, relay(confirm).publishAvailableEvents());

        assertEquals("PUBLISHED", row(id).get("status"));
        assertEquals(2, row(id).get("attempts"));
        assertEquals(List.of(id.toString(), id.toString()), sent);
    }

    @Test
    void timeoutSchedulesARetryAndTheLateConfirmationChangesNothing() {
        UUID id = append();
        var late = new CompletableFuture<Void>();
        relay(repository, properties(Duration.ofMillis(100)), eventId -> late).publishAvailableEvents();
        late.complete(null);

        assertEquals("PENDING", row(id).get("status"));
        assertEquals("PUBLISH_TIMEOUT", row(id).get("last_error"));
        assertNull(row(id).get("claim_id"));
        assertEquals(0, relay(eventId -> done()).publishAvailableEvents(), "it waits for its next attempt");
        clock.advance(Duration.ofSeconds(5));
        assertEquals(1, relay(eventId -> done()).publishAvailableEvents());
        assertNull(row(id).get("last_error"));
    }

    @Test
    void operationalErrorWaitsTheMaximumBackoff() {
        UUID id = append();
        relay(eventId -> CompletableFuture.failedFuture(new TopicAuthorizationException("acl"))).publishAvailableEvents();

        // Equal jitter over 30 minutes: never before 15.
        clock.advance(Duration.ofMinutes(14));
        assertEquals(0, relay(eventId -> done()).publishAvailableEvents());
        assertEquals("KAFKA:TopicAuthorizationException", row(id).get("last_error"));
        clock.advance(Duration.ofMinutes(16));
        assertEquals(1, relay(eventId -> done()).publishAvailableEvents());
    }

    @Test
    void oneFailureDoesNotStopTheRestOfTheBatch() {
        UUID failing = append();
        UUID publishedId = append();
        assertEquals(2, relay(eventId -> {
            if (eventId.equals(failing.toString())) throw new IllegalStateException("synchronous failure");
            return done();
        }).publishAvailableEvents());

        assertEquals("PENDING", row(failing).get("status"));
        assertEquals("PUBLISHED", row(publishedId).get("status"));
    }

    @Test
    void withoutAProducerNoAttemptsAreUsedUp() {
        UUID id = append();
        var relay = new OutboxRelay(() -> { throw new IllegalStateException("no DNS"); }, repository, transactions,
            new OutboxRetryPolicy(properties(Duration.ofSeconds(5))), properties(Duration.ofSeconds(5)), clock);

        assertEquals(0, relay.publishAvailableEvents());

        assertEquals("PENDING", row(id).get("status"));
        assertEquals(0, row(id).get("attempts"));
    }

    @Test
    void shutdownDoesNotWaitForeverAndLeavesTheEventToItsLease() throws Exception {
        UUID id = append();
        var sending = new CountDownLatch(1);
        var relay = relay(repository, properties(Duration.ofSeconds(30)), eventId -> {
            sending.countDown();
            return new CompletableFuture<>(); // never confirmed
        });
        relay.start();
        assertTrue(sending.await(10, TimeUnit.SECONDS));

        CompletableFuture.runAsync(relay::stop, pool).get(10, TimeUnit.SECONDS);

        assertFalse(relay.isRunning());
        assertEquals("PROCESSING", row(id).get("status"));
    }

    // --- Utilities ---

    private OutboxRelay relay(Function<String, CompletableFuture<Void>> reply) {
        return relay(repository, properties(Duration.ofSeconds(5)), reply);
    }

    private OutboxRelay relay(OutboxRepository repository, OutboxProperties properties,
                              Function<String, CompletableFuture<Void>> reply) {
        return new OutboxRelay(() -> new FakeMessaging(reply), repository, transactions,
            new OutboxRetryPolicy(properties),
            properties, clock);
    }

    private static OutboxProperties properties(Duration publishTimeout) {
        return new OutboxProperties(true, Duration.ofMillis(50), 50, LEASE, publishTimeout, 3, Duration.ofSeconds(5),
            Duration.ofMinutes(30), Duration.ofMillis(100), new OutboxProperties.Kafka("localhost:9092", "",
                Duration.ofMillis(10), Duration.ofMillis(50), Duration.ofMillis(10), Duration.ofSeconds(1), null), "audit.events.v1");
    }

    private static CompletableFuture<Void> done() {
        return CompletableFuture.completedFuture(null);
    }

    private List<UUID> claim(String worker, int limit) {
        return repository.claim(worker, clock.instant(), clock.instant().plus(LEASE), 3, limit).stream()
            .map(ClaimedMessage::eventId).toList();
    }

    private UUID append() {
        UUID id = UUID.randomUUID();
        transactions.executeWithoutResult(transaction -> writer.append(message(new SampleEvent(id), id)));
        return id;
    }

    private static OutboxMessage message(DomainEvent event, UUID id) {
        return new OutboxMessage(id, "sample.created", 1, "SAMPLE", "agg-1", "sample.topic.v1", "company-7", event);
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.queryForMap("SELECT status, attempts, last_error, claim_id FROM outbox_events WHERE id = ?", id);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
