package com.sanigest.outbox;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.messaging.kafka.contract.DomainEvent;
import com.sanigest.messaging.kafka.contract.EventHandler;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.messaging.kafka.contract.Subscription;
import com.sanigest.outbox.config.properties.OutboxProperties;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.policy.OutboxRetryPolicy;
import com.sanigest.outbox.repository.OutboxRepository;
import com.sanigest.outbox.service.OutboxWriter;
import com.sanigest.outbox.worker.OutboxRelay;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;

import org.apache.kafka.common.errors.NetworkException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Writer, claiming and recording results against a real PostgreSQL with db/sanigest-outbox.sql. */
@SpringBootTest(properties = {
    "spring.sql.init.mode=always",
    "spring.sql.init.schema-locations=classpath:db/sanigest-outbox.sql",
    // The test launches the rounds: the bean exists but another one is built with the fake MessagingService.
    "sanigest.outbox.enabled=false",
    "sanigest.outbox.initial-backoff=1ms",
    "sanigest.outbox.max-backoff=1ms",
    "sanigest.outbox.max-attempts=3"
})
class OutboxIntegrationTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {
        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer("postgres:17-alpine");
        }
    }

    record SampleEvent(UUID eventId, Instant occurredAt, String note) implements DomainEvent {
        @Override public String id() { return eventId.toString(); }
    }

    /** Records the sends; {@code failure} makes them all fail. */
    static class FakeMessaging implements MessagingService {
        final List<String[]> sent = new CopyOnWriteArrayList<>();
        volatile RuntimeException failure;

        @Override public CompletionStage<Void> publishSerialized(String topic, String key, String eventId, String json) {
            if (failure != null) return CompletableFuture.failedFuture(failure);
            sent.add(new String[] {topic, key, eventId, json});
            return CompletableFuture.completedFuture(null);
        }
        @Override public CompletionStage<Void> publish(String topic, DomainEvent event) { throw new UnsupportedOperationException(); }
        @Override public CompletionStage<Void> publish(String topic, String key, DomainEvent event) { throw new UnsupportedOperationException(); }
        @Override public <T extends DomainEvent> Subscription subscribe(String topic, Class<T> eventType,
            EventHandler<T> eventHandler) {
            throw new UnsupportedOperationException();
        }
        @Override public void close() {}
    }

    @Autowired OutboxWriter writer;
    @Autowired OutboxRepository repository;
    @Autowired OutboxProperties properties;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired JdbcTemplate jdbc;

    private FakeMessaging messaging;
    private OutboxRelay relay;
    private TransactionTemplate transactions;

    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE outbox_events");
        messaging = new FakeMessaging();
        transactions = new TransactionTemplate(transactionManager);
        relay = new OutboxRelay(() -> messaging, repository, transactions, new OutboxRetryPolicy(properties),
            properties,
            Clock.systemUTC());
    }

    @Test
    void appendRequiresAnActiveTransaction() {
        assertThrows(IllegalStateException.class, () -> writer.append(message(UUID.randomUUID())));
        assertEquals(0, count());
    }

    @Test
    void rolledBackTransactionLeavesNoEvent() {
        assertThrows(IllegalStateException.class, () -> transactions.executeWithoutResult(transaction -> {
            writer.append(message(UUID.randomUUID()));
            throw new IllegalStateException("business failure");
        }));
        assertEquals(0, count());
    }

    @Test
    void publishesStoredJsonWithKeyAndEventIdThenMarksPublished() {
        UUID id = UUID.randomUUID();
        transactions.executeWithoutResult(transaction -> writer.append(message(id)));

        assertEquals(1, relay.publishAvailableEvents());

        assertEquals(1, messaging.sent.size());
        String[] sent = messaging.sent.getFirst();
        assertEquals("sample.topic.v1", sent[0]);
        assertEquals("company-7", sent[1]);
        assertEquals(id.toString(), sent[2]);
        // JSONB normalizes spaces: the value is compared, in ISO-8601.
        assertTrue(sent[3].matches(".*\"occurredAt\": ?\"2026-12-23T10:00:00Z\".*"), sent[3]);
        assertEquals(Map.of("status", "PUBLISHED", "attempts", 1), row(id));
        assertEquals(0, relay.publishAvailableEvents(), "a published event is not claimed again");
    }

    @Test
    void transientFailureIsRetriedAndExhaustionEndsInFailed() throws Exception {
        UUID id = UUID.randomUUID();
        transactions.executeWithoutResult(transaction -> writer.append(message(id)));
        messaging.failure = new NetworkException("broker caído");

        for (int attempt = 1; attempt <= 3; attempt++) {
            Thread.sleep(5);
            assertEquals(1, relay.publishAvailableEvents());
        }
        assertEquals("FAILED", row(id).get("status"));
        assertEquals(3, row(id).get("attempts"));
        assertTrue(jdbc.queryForObject("SELECT last_error FROM outbox_events WHERE id = ?", String.class, id)
            .startsWith("MAX_ATTEMPTS_EXCEEDED"));
    }

    @Test
    void permanentFailureGoesStraightToFailed() {
        UUID id = UUID.randomUUID();
        transactions.executeWithoutResult(transaction -> writer.append(message(id)));
        messaging.failure = new RecordTooLargeException("demasiado grande");

        relay.publishAvailableEvents();

        assertEquals(Map.of("status", "FAILED", "attempts", 1), row(id));
    }

    @Test
    void staleClaimCannotOverwriteTheCurrentOne() {
        UUID id = UUID.randomUUID();
        transactions.executeWithoutResult(transaction -> writer.append(message(id)));
        Instant now = Instant.now();
        var first = transactions.execute(transaction -> repository.claim("a", now, now.plusSeconds(1), 10, 10))
            .getFirst();
        // The lease of "a" expires and "b" recovers the event with another claim_id.
        var second = transactions.execute(transaction -> repository.claim("b", now.plusSeconds(2), now.plusSeconds(60),
            10, 10)).getFirst();
        assertNotEquals(first.claimId(), second.claimId());

        assertEquals(Boolean.FALSE, transactions.execute(transaction -> repository.markPublished(id, first.claimId(),
            Instant.now())));
        assertEquals("PROCESSING", row(id).get("status"));
        assertEquals(Boolean.TRUE, transactions.execute(transaction -> repository.markPublished(id, second.claimId(),
            Instant.now())));
    }

    private static OutboxMessage message(UUID id) {
        return new OutboxMessage(id, "sample.created", 1, "SAMPLE", "agg-1", "sample.topic.v1", "company-7",
            new SampleEvent(id, Instant.parse("2026-12-23T10:00:00Z"), "hola"));
    }

    private int count() {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class);
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.queryForMap("SELECT status, attempts FROM outbox_events WHERE id = ?", id);
    }
}
