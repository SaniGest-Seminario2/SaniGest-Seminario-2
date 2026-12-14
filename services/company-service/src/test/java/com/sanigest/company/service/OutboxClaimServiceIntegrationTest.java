package com.sanigest.company.service;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.config.KafkaConfiguration;
import com.sanigest.messaging.kafka.contract.DomainEvent;
import com.sanigest.messaging.kafka.contract.EventHandler;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.messaging.kafka.contract.Subscription;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import com.sanigest.company.config.OutboxPublisherProperties;
import com.sanigest.company.dtos.OutboxClaimedEvent;
import com.sanigest.company.entity.OutboxEvent;
import com.sanigest.company.messaging.OutboxPublisher;
import com.sanigest.company.repository.OutboxEventRepository;
import com.sanigest.company.support.MutableClock;
import com.sanigest.company.metrics.OutboxMetrics;
import com.sanigest.company.policy.OutboxRetryPolicy;
import com.sanigest.company.utils.OutboxLogThrottle;

/**
 * Reclamación, leases, fencing tokens y registro de resultados contra PostgreSQL real (sin mocks de base de
 * datos). El reloj es controlable para vencer leases sin esperar.
 */
@Testcontainers
@DataJpaTest(properties = {
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "company.outbox.publisher.max-attempts=3",
    "company.outbox.publisher.lease-duration=2m",
    "company.outbox.publisher.publish-timeout=15s"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({OutboxClaimService.class, OutboxStateService.class, OutboxMetrics.class, KafkaConfiguration.class,
    OutboxClaimServiceIntegrationTest.Beans.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class OutboxClaimServiceIntegrationTest {

    static final Instant START = Instant.parse("2026-12-13T10:00:00Z");

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    @TestConfiguration
    static class Beans {
        @Bean
        MutableClock clock() {
            return new MutableClock(START);
        }

        @Bean
        SimpleMeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }

    @Autowired private OutboxClaimService claims;
    @Autowired private OutboxStateService state;
    @Autowired private OutboxEventRepository repository;
    @Autowired private OutboxPublisherProperties properties;
    @Autowired private OutboxMetrics metrics;
    @Autowired private SimpleMeterRegistry registry;
    @Autowired private MutableClock clock;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private DataSource dataSource;

    private final ExecutorService pool = Executors.newFixedThreadPool(4);

    @BeforeEach
    void reset() {
        clock.set(START);
        jdbc.update("DELETE FROM outbox_events");
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    // --- TC-01 ---------------------------------------------------------------------------------------------

    @Test
    void tc01_claimsEligibleEventsAndCommitsBeforeReturning() {
        double claimedBefore = counter(OutboxMetrics.CLAIMED);
        List<UUID> ids = List.of(pending(START.minusSeconds(30)), pending(START.minusSeconds(20)), pending(START));
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());

        List<OutboxClaimedEvent> claimed = claims.claimAvailableEvents(10);

        assertEquals(ids, claimed.stream().map(OutboxClaimedEvent::eventId).toList(), "orden determinista");
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive(), "la transacción ya terminó");
        Set<UUID> claimIds = new HashSet<>();
        for (OutboxClaimedEvent event : claimed) {
            assertEquals(1, event.attempts());
            assertEquals(START.plus(Duration.ofMinutes(2)), event.lockedUntil());
            assertFalse(event.reclaimedAfterExpiry());
            assertTrue(claimIds.add(event.claimId()), "claimId único por reclamación");
            // Visible desde otra conexión: la reclamación ya está confirmada.
            Map<String, Object> row = row(event.eventId());
            assertEquals("PROCESSING", row.get("status"));
            assertEquals(event.claimId(), row.get("claim_id"));
            assertEquals(claims.workerId(), row.get("locked_by"));
            assertEquals(START.plus(Duration.ofMinutes(2)), instant(row.get("locked_until")));
            assertEquals(1, row.get("attempts"));
            assertEquals(1L, row.get("version"), "el SQL nativo mantiene el versionado");
        }
        assertEquals(0, jdbc.queryForObject(
            "SELECT count(*) FROM pg_stat_activity WHERE state LIKE 'idle in transaction%'", Integer.class),
            "ninguna transacción queda abierta tras reclamar");
        assertEquals(3.0, counter(OutboxMetrics.CLAIMED) - claimedBefore);
    }

    @Test
    void tc01_respectsTheRequestedLimit() {
        for (int i = 0; i < 5; i++) {
            pending(START.minusSeconds(60 - i));
        }
        assertEquals(2, claims.claimAvailableEvents(2).size());
        assertEquals(2, count("PROCESSING"));
        assertEquals(3, count("PENDING"));
        assertTrue(claims.claimAvailableEvents(0).isEmpty());
    }

    // --- TC-02 ---------------------------------------------------------------------------------------------

    @Test
    void tc02_doesNotClaimIneligibleEvents() {
        UUID published = pending(START.minusSeconds(60));
        UUID failed = pending(START.minusSeconds(60));
        UUID future = pending(START.plusSeconds(60));
        UUID leased = pending(START.minusSeconds(60));
        var first = claims.claimAvailableEvents(10);
        assertEquals(3, first.size());
        assertTrue(state.markPublished(published, claimOf(first, published)));
        assertTrue(state.markFailed(failed, claimOf(first, failed), "INVALID_PAYLOAD"));
        // leased sigue PROCESSING con lease vigente.

        clock.advance(Duration.ofSeconds(30)); // el lease (2m) sigue vigente; future aún no vence
        assertTrue(claims.claimAvailableEvents(10).isEmpty());
        assertEquals("PROCESSING", row(leased).get("status"));
        assertEquals("PENDING", row(future).get("status"));
    }

    // --- TC-03 ---------------------------------------------------------------------------------------------

    @Test
    void tc03_concurrentWorkersSkipLockedRowsInsteadOfBlocking() throws Exception {
        for (int i = 0; i < 4; i++) {
            pending(START.minusSeconds(60 - i));
        }
        var lockedByA = new CountDownLatch(1);
        var releaseA = new CountDownLatch(1);
        var claimedByA = new AtomicReference<List<OutboxClaimedEvent>>();
        var tx = new TransactionTemplate(transactionManager);

        // Worker A reclama 2 eventos y mantiene su transacción (y los bloqueos) abierta.
        Future<?> workerA = pool.submit(() -> tx.executeWithoutResult(status -> {
            claimedByA.set(repository.claim("worker-a", START, START.plus(Duration.ofMinutes(2)), 3, 2));
            lockedByA.countDown();
            await(releaseA);
        }));
        assertTrue(lockedByA.await(10, TimeUnit.SECONDS));

        // Worker B no se bloquea: salta las filas de A y obtiene las restantes.
        var claimedByB = CompletableFuture.supplyAsync(() -> claims.claimAvailableEvents(10), pool)
            .get(10, TimeUnit.SECONDS);
        releaseA.countDown();
        workerA.get(10, TimeUnit.SECONDS);

        Set<UUID> a = ids(claimedByA.get());
        Set<UUID> b = ids(claimedByB);
        assertEquals(2, a.size());
        assertEquals(2, b.size());
        assertTrue(Collections.disjoint(a, b), "ningún evento reclamado por ambos workers");
        assertEquals(4, count("PROCESSING"));
    }

    @Test
    void tc03_parallelClaimersClaimEachEventExactlyOnce() throws Exception {
        int total = 40;
        for (int i = 0; i < total; i++) {
            pending(START.minusSeconds(i));
        }
        List<Future<List<UUID>>> workers = new ArrayList<>();
        var go = new CountDownLatch(1);
        for (int w = 0; w < 4; w++) {
            workers.add(pool.submit(() -> {
                await(go);
                List<UUID> mine = new ArrayList<>();
                List<OutboxClaimedEvent> batch;
                while (!(batch = claims.claimAvailableEvents(3)).isEmpty()) {
                    batch.forEach(e -> mine.add(e.eventId()));
                }
                return mine;
            }));
        }
        go.countDown();
        List<UUID> all = new ArrayList<>();
        for (var worker : workers) {
            all.addAll(worker.get(30, TimeUnit.SECONDS));
        }
        assertEquals(total, all.size(), "cada evento se reclamó una vez");
        assertEquals(total, new HashSet<>(all).size());
        assertEquals(total, jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE attempts = 1 AND status = 'PROCESSING'", Integer.class));
    }

    // --- TC-04 ---------------------------------------------------------------------------------------------

    @Test
    void tc04_expiredLeaseCanBeReclaimedWithNewClaimId() {
        double expiredBefore = counter(OutboxMetrics.LEASE_EXPIRED);
        UUID id = pending(START);
        var first = claims.claimAvailableEvents(1).getFirst();

        clock.advance(Duration.ofMinutes(2)); // locked_until <= now
        var second = claims.claimAvailableEvents(1);

        assertEquals(1, second.size());
        assertEquals(id, second.getFirst().eventId(), "mismo eventId");
        assertNotEquals(first.claimId(), second.getFirst().claimId());
        assertEquals(2, second.getFirst().attempts());
        assertTrue(second.getFirst().reclaimedAfterExpiry());
        assertEquals(1.0, counter(OutboxMetrics.LEASE_EXPIRED) - expiredBefore);
    }

    // --- TC-05 ---------------------------------------------------------------------------------------------

    @Test
    void tc05_staleWorkerCannotOverwriteNewerClaim() {
        UUID id = pending(START);
        var workerA = claims.claimAvailableEvents(1).getFirst();
        clock.advance(Duration.ofMinutes(3));
        var workerB = claims.claimAvailableEvents(1).getFirst();
        Map<String, Object> before = row(id);

        // Resultados tardíos del worker A: todos rechazados.
        assertFalse(state.markPublished(id, workerA.claimId()));
        assertFalse(state.scheduleRetry(id, workerA.claimId(), clock.instant().plusSeconds(5), "PUBLISH_TIMEOUT"));
        assertFalse(state.markFailed(id, workerA.claimId(), "INVALID_PAYLOAD"));
        assertEquals(before, row(id), "el estado de B permanece intacto");

        assertTrue(state.markPublished(id, workerB.claimId()));
        // Una vez PUBLISHED, ningún resultado antiguo lo devuelve a PENDING.
        assertFalse(state.scheduleRetry(id, workerB.claimId(), clock.instant(), "PUBLISH_TIMEOUT"));
        assertEquals("PUBLISHED", row(id).get("status"));
    }

    // --- TC-06 ---------------------------------------------------------------------------------------------

    @Test
    void tc06_retryReleasesLeaseAndKeepsAttempts() {
        UUID id = pending(START);
        var claimed = claims.claimAvailableEvents(1).getFirst();
        Instant next = START.plusSeconds(5);

        assertTrue(state.scheduleRetry(id, claimed.claimId(), next, "KAFKA_RETRIABLE:NetworkException"));

        Map<String, Object> row = row(id);
        assertEquals("PENDING", row.get("status"));
        assertEquals(next, instant(row.get("next_attempt_at")));
        assertEquals(1, row.get("attempts"), "attempts se conserva");
        assertNull(row.get("locked_by"));
        assertNull(row.get("locked_until"));
        assertNull(row.get("claim_id"));
        assertEquals("KAFKA_RETRIABLE:NetworkException", row.get("last_error"));

        // No vuelve a reclamarse antes de next_attempt_at, sí después.
        assertTrue(claims.claimAvailableEvents(1).isEmpty());
        clock.advance(Duration.ofSeconds(5));
        assertEquals(2, claims.claimAvailableEvents(1).getFirst().attempts());
    }

    @Test
    void tc06_unsafeErrorTextIsNeverStored() {
        UUID id = pending(START);
        var claimed = claims.claimAvailableEvents(1).getFirst();

        assertTrue(state.scheduleRetry(id, claimed.claimId(), START.plusSeconds(5), "fallo con persona@example.com y {\"token\":\"x\"}"));

        assertEquals(OutboxStateService.UNKNOWN_ERROR, row(id).get("last_error"));
    }

    // --- TC-07 ---------------------------------------------------------------------------------------------

    @Test
    void tc07_publishedEventReleasesLeaseAndIsNeverReclaimed() {
        UUID id = pending(START);
        var claimed = claims.claimAvailableEvents(1).getFirst();
        clock.advance(Duration.ofSeconds(1));

        assertTrue(state.markPublished(id, claimed.claimId()));

        Map<String, Object> row = row(id);
        assertEquals("PUBLISHED", row.get("status"));
        assertEquals(START.plusSeconds(1), instant(row.get("published_at")));
        assertNull(row.get("locked_by"));
        assertNull(row.get("locked_until"));
        assertNull(row.get("claim_id"));
        assertNull(row.get("last_error"));
        assertEquals(1, row.get("attempts"));

        clock.advance(Duration.ofDays(30));
        assertTrue(claims.claimAvailableEvents(10).isEmpty());
    }

    // --- TC-08 ---------------------------------------------------------------------------------------------

    @Test
    void tc08_lastAttemptFailureMarksFailed() {
        UUID id = pending(START);
        var policy = new OutboxRetryPolicy(properties, () -> 1.0);
        OutboxClaimedEvent claimed = null;
        for (int attempt = 1; attempt <= properties.maxAttempts(); attempt++) {
            claimed = claims.claimAvailableEvents(1).getFirst();
            assertEquals(attempt, claimed.attempts());
            var decision = policy.decide(claimed.attempts(), policy.classify(new java.util.concurrent.TimeoutException()), clock.instant());
            if (decision instanceof OutboxRetryPolicy.Retry retry) {
                assertTrue(state.scheduleRetry(id, claimed.claimId(), retry.nextAttemptAt(), retry.code()));
                clock.set(retry.nextAttemptAt());
            } else {
                assertTrue(state.markFailed(id, claimed.claimId(), ((OutboxRetryPolicy.Fail) decision).code()));
            }
        }
        Map<String, Object> row = row(id);
        assertEquals("FAILED", row.get("status"));
        assertEquals(3, row.get("attempts"));
        assertEquals("MAX_ATTEMPTS_EXCEEDED last=PUBLISH_TIMEOUT", row.get("last_error"));
        clock.advance(Duration.ofDays(1));
        assertTrue(claims.claimAvailableEvents(10).isEmpty(), "FAILED no se reintenta automáticamente");
    }

    @Test
    void tc08_expiredLeaseOnLastAttemptMarksFailedInsteadOfStayingProcessing() {
        double staleBefore = counter(OutboxMetrics.PROCESSING_STALE);
        UUID id = pending(START);
        for (int attempt = 1; attempt <= 3; attempt++) {
            var claimed = claims.claimAvailableEvents(1);
            assertEquals(1, claimed.size());
            clock.advance(Duration.ofMinutes(3)); // el proceso "cae": nadie registra el resultado
        }
        assertEquals(3, row(id).get("attempts"));

        assertTrue(claims.claimAvailableEvents(10).isEmpty());

        Map<String, Object> row = row(id);
        assertEquals("FAILED", row.get("status"));
        assertEquals("LEASE_EXPIRED_MAX_ATTEMPTS", row.get("last_error"));
        assertNull(row.get("claim_id"));
        assertNull(row.get("locked_until"));
        assertEquals(1.0, counter(OutboxMetrics.PROCESSING_STALE) - staleBefore);
    }

    @Test
    void tc08_pendingEventsBeyondLoweredMaxAttemptsAreQuarantined() {
        UUID id = pending(START);
        jdbc.update("UPDATE outbox_events SET attempts = 5, last_error = 'PUBLISH_TIMEOUT' WHERE id = ?", id);

        assertTrue(claims.claimAvailableEvents(10).isEmpty());

        assertEquals("FAILED", row(id).get("status"));
        assertEquals("MAX_ATTEMPTS_EXCEEDED last=PUBLISH_TIMEOUT", row(id).get("last_error"));
    }

    // --- TC-09 ---------------------------------------------------------------------------------------------

    @Test
    void tc09_kafkaPublicationRunsWithoutAnOpenDatabaseTransaction() {
        UUID id = pending(START);
        var observed = new AtomicReference<String>();
        var messaging = new RecordingMessaging(() -> {
            boolean tx = TransactionSynchronizationManager.isActualTransactionActive();
            int idleInTx = jdbc.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE state LIKE 'idle in transaction%'", Integer.class);
            observed.set("tx=" + tx + ",idleInTx=" + idleInTx);
            return CompletableFuture.completedFuture(null);
        });
        var publisher = publisher(messaging, state);

        assertEquals(1, publisher.publishAvailableEvents());
        publisher.stop();

        assertEquals("tx=false,idleInTx=0", observed.get());
        assertEquals("PUBLISHED", row(id).get("status"));
    }

    // --- TC-10 ---------------------------------------------------------------------------------------------

    @Test
    void tc10_failedStateUpdateAfterPublishLeavesEventRecoverable() {
        UUID id = pending(START);
        var sent = new ArrayList<String>();
        var messaging = new RecordingMessaging(() -> CompletableFuture.completedFuture(null), sent);
        var broken = new OutboxStateService(repository, clock) {
            @Override
            public boolean markPublished(UUID eventId, UUID claimId) {
                throw new DataAccessResourceFailureException("PostgreSQL no disponible (inyectado)");
            }
        };
        var publisher = publisher(messaging, broken);

        publisher.publishAvailableEvents();
        publisher.stop();

        assertEquals("PROCESSING", row(id).get("status"), "Kafka confirmó pero el estado no se registró");
        clock.advance(Duration.ofMinutes(2));
        var recovered = claims.claimAvailableEvents(1);
        assertEquals(id, recovered.getFirst().eventId(), "recuperable mediante el lease, con el mismo eventId");
        assertEquals(2, recovered.getFirst().attempts());
        assertEquals(List.of(id.toString()), sent);
    }

    // --- Migración -----------------------------------------------------------------------------------------

    @Test
    void schemaScriptRecoversProcessingRowsFromPreviousVersion() {
        UUID id = pending(START);
        // Fila PROCESSING sin claim_id, como podría dejarla una versión anterior (sin la restricción nueva).
        jdbc.execute("ALTER TABLE outbox_events DROP CONSTRAINT ck_outbox_events_claim");
        jdbc.update("UPDATE outbox_events SET status = 'PROCESSING', attempts = 1, locked_by = 'old', "
            + "locked_until = now() + interval '1 hour' WHERE id = ?", id);

        new ResourceDatabasePopulator(new ClassPathResource("db/outbox-publisher.sql")).execute(dataSource);

        Map<String, Object> row = row(id);
        assertEquals("PENDING", row.get("status"), "vuelve a PENDING; no se descarta");
        assertNull(row.get("locked_by"));
        assertEquals(1, row.get("attempts"));
        assertEquals(1, jdbc.queryForObject(
            "SELECT count(*) FROM pg_constraint WHERE conname = 'ck_outbox_events_claim'", Integer.class));
        // Idempotente: una segunda ejecución no cambia nada.
        new ResourceDatabasePopulator(new ClassPathResource("db/outbox-publisher.sql")).execute(dataSource);
        assertEquals(row.get("version"), row(id).get("version"));
    }

    // --- Utilidades ----------------------------------------------------------------------------------------

    private OutboxPublisher publisher(MessagingService messaging, OutboxStateService stateService) {
        var executor = Executors.newFixedThreadPool(properties.maxConcurrency());
        return new OutboxPublisher(() -> messaging, claims, stateService, new OutboxRetryPolicy(properties, () -> 1.0),
            properties, metrics, clock, executor, new OutboxLogThrottle(Duration.ofMinutes(1), clock));
    }

    private UUID pending(Instant at) {
        UUID id = UUID.randomUUID();
        repository.saveAndFlush(new OutboxEvent(id, "COMPANY_INVITATION", id.toString(), "company.invitation.created", 1,
            "company.invitation.delivery.v1", id.toString(), "{\"eventId\":\"" + id + "\"}", at));
        return id;
    }

    private Map<String, Object> row(UUID id) {
        return jdbc.queryForMap("SELECT status, claim_id, locked_by, locked_until, attempts, next_attempt_at, "
            + "published_at, last_error, version FROM outbox_events WHERE id = ?", id);
    }

    private double counter(String name) {
        return registry.get(name).counter().count();
    }

    private int count(String status) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE status = ?", Integer.class, status);
    }

    private static Instant instant(Object value) {
        if (value instanceof java.sql.Timestamp ts) {
            return ts.toInstant();
        }
        if (value instanceof OffsetDateTime odt) {
            return odt.toInstant();
        }
        throw new IllegalArgumentException(String.valueOf(value));
    }

    private static UUID claimOf(List<OutboxClaimedEvent> events, UUID id) {
        return events.stream().filter(e -> e.eventId().equals(id)).findFirst().orElseThrow().claimId();
    }

    private static Set<UUID> ids(List<OutboxClaimedEvent> events) {
        Set<UUID> result = new HashSet<>();
        events.forEach(e -> result.add(e.eventId()));
        return result;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timeout esperando la señal de la prueba");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** MessagingService mínimo para observar la publicación sin Kafka. */
    static final class RecordingMessaging implements MessagingService {
        private final java.util.function.Supplier<CompletionStage<Void>> result;
        private final List<String> sentEventIds;

        RecordingMessaging(java.util.function.Supplier<CompletionStage<Void>> result) {
            this(result, new ArrayList<>());
        }

        RecordingMessaging(java.util.function.Supplier<CompletionStage<Void>> result, List<String> sentEventIds) {
            this.result = result;
            this.sentEventIds = Collections.synchronizedList(sentEventIds);
        }

        @Override
        public CompletionStage<Void> publishSerialized(String topic, String partitionKey, String eventId, String jsonPayload) {
            sentEventIds.add(eventId);
            return result.get();
        }

        @Override
        public CompletionStage<Void> publish(String topic, DomainEvent event) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<Void> publish(String topic, String partitionKey, DomainEvent event) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T extends DomainEvent> Subscription subscribe(String topic, Class<T> eventType, EventHandler<T> handler) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {}
    }
}
