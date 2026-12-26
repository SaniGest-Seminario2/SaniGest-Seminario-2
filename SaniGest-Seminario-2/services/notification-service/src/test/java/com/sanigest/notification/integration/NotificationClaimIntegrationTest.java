package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.sanigest.notification.enums.MailDeliveryMode;
import com.sanigest.notification.config.NotificationDeliveryProperties;
import com.sanigest.notification.dtos.ClaimedNotification;
import com.sanigest.notification.dtos.EmailDeliveryResult;
import com.sanigest.notification.service.NotificationClaimService;
import com.sanigest.notification.metrics.NotificationDeliveryMetrics;
import com.sanigest.notification.service.NotificationDeliveryStateService;
import com.sanigest.notification.service.NotificationPayloadCleanupService;
import com.sanigest.notification.validation.EventValidator;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.enums.InboxProcessingResult;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;
import com.sanigest.notification.support.InboxDeliveries;
import com.sanigest.notification.support.InvitationEventFixtures;
import com.sanigest.notification.support.MutableClock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * §36: reclamación, leases, fencing tokens, recuperación y limpieza contra PostgreSQL 17 real (Testcontainers). Las
 * notificaciones se crean por el camino real del Inbox. El tiempo lo controla un {@link MutableClock}: los leases y las
 * invitaciones vencen sin esperar. Sin SMTP: la aceptación se simula con un {@link EmailDeliveryResult} (las pruebas
 * con Mailpit están en {@link NotificationDeliveryIntegrationTest}). El worker y la limpieza programada están
 * deshabilitados (perfil de pruebas): cada paso se ejecuta explícitamente.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
class NotificationClaimIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    static final Instant START = Instant.parse("2026-12-14T15:00:00Z");
    static final MutableClock CLOCK = new MutableClock(START);

    @TestConfiguration
    static class Clocks {
        @Bean
        @Primary
        Clock testClock() {
            return CLOCK;
        }
    }

    @Autowired EventValidator validator;
    @Autowired InboxEventService inbox;
    @Autowired NotificationClaimService claims;
    @Autowired NotificationDeliveryStateService state;
    @Autowired NotificationPayloadCleanupService cleanup;
    @Autowired NotificationDeliveryProperties properties;
    @Autowired NotificationDeliveryMetrics metrics;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean NotificationRepository notifications;
    @MockitoSpyBean NotificationPayloadRepository payloads;

    @BeforeEach
    void clean() {
        CLOCK.set(START);
        jdbc.execute("TRUNCATE inbox_events, rejected_kafka_messages, notification_payloads, notifications");
        reset(notifications);
        reset(payloads);
    }

    @AfterEach
    void resetSpies() {
        reset(notifications);
        reset(payloads);
    }

    // ---------- apoyo ----------

    record Persisted(UUID notificationId, InvitationEventFixtures.Fixture fixture) {}

    Persisted persist(Duration ttl) {
        var fixture = InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(),
            "owner." + UUID.randomUUID().toString().substring(0, 8) + "@example.com", CLOCK.instant().minusSeconds(60), ttl);
        assertEquals(InboxProcessingResult.PROCESSED, InboxDeliveries.deliver(validator, inbox, fixture.json(), CLOCK.instant()));
        UUID id = jdbc.queryForObject("SELECT id FROM notifications WHERE source_event_id = ?", UUID.class, fixture.eventId());
        return new Persisted(id, fixture);
    }

    Persisted persist() {
        return persist(Duration.ofHours(48));
    }

    Map<String, Object> row(UUID id) {
        return jdbc.queryForMap("SELECT * FROM notifications WHERE id = ?", id);
    }

    String status(UUID id) {
        return (String) row(id).get("status");
    }

    boolean hasProtectedData(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT protected_data IS NOT NULL FROM notification_payloads WHERE notification_id = ?", Boolean.class, id));
    }

    ClaimedNotification claimOne() {
        List<ClaimedNotification> claimed = claims.claimAvailableNotifications(5);
        assertEquals(1, claimed.size());
        return claimed.get(0);
    }

    EmailDeliveryResult accepted() {
        return new EmailDeliveryResult("<" + UUID.randomUUID() + "@sanigest.local>", CLOCK.instant(), MailDeliveryMode.CAPTURE);
    }

    Instant micros(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS);
    }

    static Instant instant(Object timestamp) {
        return timestamp == null ? null : ((java.sql.Timestamp) timestamp).toInstant();
    }

    void expireLease() {
        CLOCK.advance(properties.leaseDuration().plusSeconds(1));
    }

    // ---------- TC-01 ----------

    @Test
    void tc01ClaimIsCommittedWithLeaseClaimIdWorkerAndAttempt() {
        var p = persist();
        ClaimedNotification c = claimOne();

        // Lectura fuera de cualquier transacción: la reclamación ya está confirmada antes de cualquier SMTP.
        Map<String, Object> r = row(p.notificationId());
        assertEquals("PROCESSING", r.get("status"));
        assertEquals(c.claimId(), r.get("claim_id"));
        assertEquals(claims.workerId(), r.get("locked_by"));
        assertTrue(claims.workerId().matches("[A-Za-z0-9._-]+-\\d+-[0-9a-f]{8}"), claims.workerId());
        assertEquals(micros(START.plus(properties.leaseDuration())), instant(r.get("locked_until")));
        assertEquals(1, r.get("attempts"));
        assertNull(r.get("delivery_started_at"));
        assertEquals(p.notificationId(), c.notificationId());
        assertEquals(1, c.attempts());
        assertFalse(c.reclaimedAfterLeaseExpiry());
        assertTrue(hasProtectedData(p.notificationId()), "el material sigue disponible para el envío");
        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "con lease vigente no se reclama otra vez");
    }

    // ---------- TC-02 ----------

    @Test
    void tc02RowLockedByAnotherTransactionIsSkippedNotClaimedTwice() throws Exception {
        var p = persist();
        var other = new NotificationClaimService(notifications, payloads, properties, metrics, CLOCK, "worker-b");
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<List<ClaimedNotification>> a = pool.submit(() -> tx.execute(s -> {
                List<ClaimedNotification> claimed = other.claimAvailableNotifications(5);
                locked.countDown();
                await(release);
                return claimed; // commit al salir
            }));
            assertTrue(locked.await(10, TimeUnit.SECONDS));
            assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "SKIP LOCKED: la fila bloqueada se salta");
            release.countDown();
            assertEquals(1, a.get(10, TimeUnit.SECONDS).size());
            assertEquals("worker-b", row(p.notificationId()).get("locked_by"));
            assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "tras el commit, el lease vigente la protege");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void tc02ConcurrentWorkersNeverClaimTheSameNotification() throws Exception {
        int total = 40;
        for (int i = 0; i < total; i++) {
            persist();
        }
        int workers = 4;
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        var start = new CountDownLatch(1);
        try {
            List<Future<List<ClaimedNotification>>> futures = new ArrayList<>();
            for (int w = 0; w < workers; w++) {
                var service = new NotificationClaimService(notifications, payloads, properties, metrics, CLOCK, "worker-" + w);
                Callable<List<ClaimedNotification>> task = () -> {
                    await(start);
                    List<ClaimedNotification> mine = new ArrayList<>();
                    List<ClaimedNotification> batch;
                    do {
                        batch = tx.execute(s -> service.claimAvailableNotifications(3));
                        mine.addAll(batch);
                    } while (!batch.isEmpty());
                    return mine;
                };
                futures.add(pool.submit(task));
            }
            start.countDown();
            List<UUID> all = Collections.synchronizedList(new ArrayList<>());
            Set<UUID> claimIds = new HashSet<>();
            for (var f : futures) {
                for (ClaimedNotification c : f.get(60, TimeUnit.SECONDS)) {
                    all.add(c.notificationId());
                    claimIds.add(c.claimId());
                }
            }
            assertEquals(total, all.size(), "todas reclamadas exactamente una vez");
            assertEquals(total, new HashSet<>(all).size(), "ninguna duplicada");
            assertEquals(total, claimIds.size(), "claimId único por reclamación");
            assertEquals(total, jdbc.queryForObject(
                "SELECT count(*) FROM notifications WHERE status = 'PROCESSING' AND attempts = 1", Integer.class));
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------- TC-03 ----------

    @Test
    void tc03StaleWorkerCannotOverwriteANewerClaim() {
        var p = persist();
        ClaimedNotification first = claimOne();
        expireLease();
        ClaimedNotification second = claimOne();

        assertNotEquals(first.claimId(), second.claimId());
        assertTrue(second.reclaimedAfterLeaseExpiry());
        assertEquals(2, second.attempts());
        assertFalse(state.markDeliveryStarted(p.notificationId(), first.claimId()));
        assertFalse(state.markSent(p.notificationId(), first.claimId(), accepted()));
        assertFalse(state.scheduleRetry(p.notificationId(), first.claimId(), CLOCK.instant(), "X", false));
        assertFalse(state.markFailed(p.notificationId(), first.claimId(), "X"));
        assertFalse(state.markExpired(p.notificationId(), first.claimId(), "X"));
        assertFalse(state.markDeliveryUnknown(p.notificationId(), first.claimId(), "X"));

        Map<String, Object> r = row(p.notificationId());
        assertEquals("PROCESSING", r.get("status"));
        assertEquals(second.claimId(), r.get("claim_id"));
        assertTrue(hasProtectedData(p.notificationId()));
        assertTrue(state.markDeliveryStarted(p.notificationId(), second.claimId()), "la reclamación vigente sí puede");
    }

    // ---------- TC-04 / TC-10 ----------

    @Test
    void tc04tc10SentRecordsAcceptanceReleasesLeaseClearsSecretAndIsNeverReclaimed() {
        var p = persist();
        ClaimedNotification c = claimOne();
        assertTrue(state.markDeliveryStarted(p.notificationId(), c.claimId()));
        CLOCK.advance(Duration.ofSeconds(2));
        EmailDeliveryResult result = accepted();
        assertTrue(state.markSent(p.notificationId(), c.claimId(), result));

        Map<String, Object> r = row(p.notificationId());
        assertEquals("SENT", r.get("status"));
        assertEquals(micros(result.acceptedAt()), instant(r.get("sent_at")));
        assertEquals(result.messageId(), r.get("smtp_message_id"));
        assertNull(r.get("locked_by"));
        assertNull(r.get("locked_until"));
        assertNull(r.get("claim_id"));
        assertNull(r.get("last_error_code"));
        assertNotNull(r.get("delivery_started_at"), "trazabilidad del envío");
        assertFalse(hasProtectedData(p.notificationId()), "material cifrado eliminado en la misma transacción");
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM notification_payloads WHERE template_data IS NOT NULL",
            Integer.class), "los datos de plantilla y la fila se conservan");

        // TC-10
        CLOCK.advance(Duration.ofDays(30));
        claims.recoverAbandoned();
        assertTrue(claims.claimAvailableNotifications(5).isEmpty());
        assertEquals("SENT", status(p.notificationId()), "SENT nunca vuelve a PENDING ni pasa a EXPIRED");
        assertFalse(state.scheduleRetry(p.notificationId(), c.claimId(), CLOCK.instant(), "X", false));
        assertEquals("SENT", status(p.notificationId()));
    }

    // ---------- TC-05 ----------

    @Test
    void tc05SentAndSecretCleanupCommitTogetherOrNotAtAll() {
        var p = persist();
        ClaimedNotification c = claimOne();
        assertTrue(state.markDeliveryStarted(p.notificationId(), c.claimId()));
        doThrow(new DataAccessResourceFailureException("simulado")).when(payloads).clearProtectedData(any(), any());

        assertThrows(DataAccessResourceFailureException.class, () -> state.markSent(p.notificationId(), c.claimId(), accepted()));

        Map<String, Object> r = row(p.notificationId());
        assertEquals("PROCESSING", r.get("status"), "SENT revertido junto con la limpieza");
        assertNull(r.get("sent_at"));
        assertEquals(c.claimId(), r.get("claim_id"));
        assertTrue(hasProtectedData(p.notificationId()), "material intacto: nada se confirmó a medias");
        // La reversión de PostgreSQL no deshace el correo aceptado: al vencer el lease queda DELIVERY_UNKNOWN.
        reset(payloads);
        expireLease();
        claims.recoverAbandoned();
        assertEquals("DELIVERY_UNKNOWN", status(p.notificationId()));
    }

    // ---------- TC-06 ----------

    @Test
    void tc06RecoverableFailureReschedulesKeepingAttemptsAndSecret() {
        var p = persist();
        ClaimedNotification c = claimOne();
        assertTrue(state.markDeliveryStarted(p.notificationId(), c.claimId()));
        Instant next = CLOCK.instant().plusSeconds(5);
        assertTrue(state.scheduleRetry(p.notificationId(), c.claimId(), next, "MAIL_CONNECTION_FAILED", false));

        Map<String, Object> r = row(p.notificationId());
        assertEquals("PENDING", r.get("status"));
        assertEquals(micros(next), instant(r.get("next_attempt_at")));
        assertEquals(1, r.get("attempts"));
        assertEquals("MAIL_CONNECTION_FAILED", r.get("last_error_code"));
        assertNull(r.get("claim_id"));
        assertNull(r.get("locked_until"));
        assertNull(r.get("delivery_started_at"), "no aceptación cierta: se reinicia el marcador");
        assertTrue(hasProtectedData(p.notificationId()), "disponible para el próximo intento");

        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "respeta next_attempt_at");
        CLOCK.advance(Duration.ofSeconds(5));
        assertEquals(2, claimOne().attempts(), "un intento por reclamación, sin doble incremento");
    }

    @Test
    void configurationDecisionRefundsTheAttempt() {
        var p = persist();
        ClaimedNotification c = claimOne();
        assertTrue(state.scheduleRetry(p.notificationId(), c.claimId(), CLOCK.instant().plusSeconds(300), "MAIL_DISABLED", true));
        assertEquals(0, row(p.notificationId()).get("attempts"));
    }

    // ---------- TC-07 ----------

    @Test
    void tc07LeaseExpiredBeforeSmtpIsRecoveredWithANewClaim() {
        var p = persist();
        ClaimedNotification abandoned = claimOne();
        expireLease();
        var result = claims.recoverAbandoned();
        assertEquals(0, result.unknown());
        assertEquals("PROCESSING", status(p.notificationId()), "la recuperación no la toca: la reclama de nuevo el worker");

        ClaimedNotification recovered = claimOne();
        assertTrue(recovered.reclaimedAfterLeaseExpiry());
        assertNotEquals(abandoned.claimId(), recovered.claimId());
        assertEquals(2, recovered.attempts());
    }

    @Test
    void scenarioDAbandonedClaimsExhaustAttemptsAndFail() {
        var p = persist();
        for (int i = 1; i <= properties.maxAttempts(); i++) {
            assertEquals(i, claimOne().attempts());
            expireLease();
        }
        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "sin intentos restantes no se reclama");
        assertEquals(1, claims.recoverAbandoned().failed());
        Map<String, Object> r = row(p.notificationId());
        assertEquals("FAILED", r.get("status"));
        assertEquals("LEASE_EXPIRED_MAX_ATTEMPTS", r.get("last_error_code"));
        assertNull(r.get("claim_id"), "nunca queda indefinidamente PROCESSING");
    }

    // ---------- TC-08 ----------

    @Test
    void tc08LeaseExpiredAfterSmtpStartBecomesDeliveryUnknownAndIsNotResent() {
        var p = persist();
        ClaimedNotification c = claimOne();
        assertTrue(state.markDeliveryStarted(p.notificationId(), c.claimId()));
        expireLease();

        assertEquals(1, claims.recoverAbandoned().unknown());
        Map<String, Object> r = row(p.notificationId());
        assertEquals("DELIVERY_UNKNOWN", r.get("status"));
        assertEquals("LEASE_EXPIRED_AFTER_DELIVERY_START", r.get("last_error_code"));
        assertNotNull(r.get("delivery_started_at"));
        assertNull(r.get("claim_id"));
        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "sin reenvío automático");
        assertTrue(hasProtectedData(p.notificationId()), "conservado solo hasta que la invitación vence");

        // Respuesta tardía del worker antiguo: no cambia el estado, deja evidencia sanitizada.
        EmailDeliveryResult late = accepted();
        assertFalse(state.markSent(p.notificationId(), c.claimId(), late));
        assertTrue(state.recordLateAcceptance(p.notificationId(), late));
        r = row(p.notificationId());
        assertEquals("DELIVERY_UNKNOWN", r.get("status"));
        assertEquals(late.messageId(), r.get("smtp_message_id"));
        assertEquals("LATE_SMTP_ACCEPTANCE", r.get("last_error_code"));

        // Al vencer la invitación se elimina el secreto aunque el resultado siga desconocido.
        CLOCK.advance(Duration.ofHours(49));
        claims.recoverAbandoned();
        assertEquals("DELIVERY_UNKNOWN", status(p.notificationId()), "la expiración no oculta la ambigüedad");
        assertEquals(1, cleanup.clearRetiredSecrets());
        assertFalse(hasProtectedData(p.notificationId()));
    }

    @Test
    void ambiguousAbandonedDeliveryIsRequeuedOnlyWithExplicitPolicy() {
        var p = persist();
        ClaimedNotification c = claimOne();
        assertTrue(state.markDeliveryStarted(p.notificationId(), c.claimId()));
        expireLease();
        var optIn = new NotificationDeliveryProperties(true, properties.pollInterval(), properties.batchSize(),
            properties.maxConcurrency(), properties.leaseDuration(), properties.maxAttempts(), properties.initialBackoff(),
            properties.maxBackoff(), true, properties.shutdownTimeout(), false, properties.cleanupInterval(),
            properties.cleanupBatchSize());
        var service = new NotificationClaimService(notifications, payloads, optIn, metrics, CLOCK, "worker-opt-in");
        assertEquals(1, tx.execute(s -> service.recoverAbandoned()).requeued());
        Map<String, Object> r = row(p.notificationId());
        assertEquals("PENDING", r.get("status"));
        assertNull(r.get("delivery_started_at"));
    }

    // ---------- TC-09 ----------

    @Test
    void tc09ExpiredInvitationsAreExpiredWithoutSendingAndTheirSecretRemoved() {
        var pending = persist(Duration.ofHours(1));
        var abandoned = persist(Duration.ofHours(1));
        tx.executeWithoutResult(s -> jdbc.update("UPDATE notifications SET next_attempt_at = ? WHERE id = ?",
            java.sql.Timestamp.from(START.plusSeconds(600)), pending.notificationId()));
        ClaimedNotification c = claimOne();
        assertEquals(abandoned.notificationId(), c.notificationId());
        CLOCK.advance(Duration.ofHours(1));

        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "vencidas no se reclaman");
        assertEquals(2, claims.recoverAbandoned().expired());
        for (UUID id : List.of(pending.notificationId(), abandoned.notificationId())) {
            Map<String, Object> r = row(id);
            assertEquals("EXPIRED", r.get("status"));
            assertNull(r.get("sent_at"));
            assertNull(r.get("claim_id"));
            assertFalse(hasProtectedData(id), "secreto eliminado");
        }
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM inbox_events WHERE status = 'PROCESSED'", Integer.class),
            "historial y deduplicación conservados");
        assertFalse(state.markExpired(abandoned.notificationId(), c.claimId(), "X"));
    }

    // ---------- TC-11 ----------

    @Test
    void tc11ReplayAfterSentAndCleanupCreatesNothingAndDoesNotRestartDelivery() {
        var p = persist();
        ClaimedNotification c = claimOne();
        assertTrue(state.markDeliveryStarted(p.notificationId(), c.claimId()));
        assertTrue(state.markSent(p.notificationId(), c.claimId(), accepted()));
        assertFalse(hasProtectedData(p.notificationId()));

        CLOCK.advance(Duration.ofMinutes(10));
        assertEquals(InboxProcessingResult.DUPLICATE,
            InboxDeliveries.deliver(validator, inbox, p.fixture().json(), CLOCK.instant()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM notifications", Integer.class));
        assertFalse(hasProtectedData(p.notificationId()), "el payload no se reconstruye");
        Map<String, Object> r = row(p.notificationId());
        assertEquals("SENT", r.get("status"));
        assertEquals(1, r.get("attempts"));
        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "la entrega no se reinicia");
    }

    // ---------- TC-12 ----------

    @Test
    void tc12DatabaseFailureAfterSmtpAcceptanceIsRecognisedAsAmbiguous() {
        var p = persist();
        ClaimedNotification c = claimOne();
        assertTrue(state.markDeliveryStarted(p.notificationId(), c.claimId()));
        doThrow(new DataAccessResourceFailureException("simulado"))
            .when(notifications).markSent(any(), any(), any(), any(), any());

        assertThrows(DataAccessResourceFailureException.class, () -> state.markSent(p.notificationId(), c.claimId(), accepted()));
        reset(notifications);

        Map<String, Object> r = row(p.notificationId());
        assertEquals("PROCESSING", r.get("status"));
        assertNotNull(r.get("delivery_started_at"), "estado suficiente para reconocer la ambigüedad");
        expireLease();
        claims.recoverAbandoned();
        assertEquals("DELIVERY_UNKNOWN", status(p.notificationId()));
        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "sin reenvío automático");
    }

    // ---------- limpieza y esquema ----------

    @Test
    void cleanupKeepsSecretsWhileUsefulAndNeverDeletesHistory() {
        var failed = persist();
        var pending = persist();
        ClaimedNotification c = claims.claimAvailableNotifications(1).get(0);
        UUID failedId = c.notificationId();
        UUID pendingId = failedId.equals(failed.notificationId()) ? pending.notificationId() : failed.notificationId();
        assertTrue(state.markFailed(failedId, c.claimId(), "MAIL_PERMANENT_REJECTION"));

        assertEquals(0, cleanup.clearRetiredSecrets(), "FAILED vigente y PENDING conservan el material");
        assertTrue(hasProtectedData(failedId));
        CLOCK.advance(Duration.ofHours(49));
        assertEquals(2, cleanup.clearRetiredSecrets());
        assertFalse(hasProtectedData(failedId));
        assertFalse(hasProtectedData(pendingId));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM notifications", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM notification_payloads", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM inbox_events", Integer.class));
    }

    @Test
    void schemaAcceptsDeliveryUnknownAndRejectsInconsistentRows() {
        String check = jdbc.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
            + "WHERE conname = 'notifications_status_check'", String.class);
        assertTrue(check.contains("DELIVERY_UNKNOWN"), check);
        var p = persist();
        assertThrows(Exception.class, () -> jdbc.update(
            "UPDATE notifications SET status = 'DELIVERY_UNKNOWN' WHERE id = ?", p.notificationId()),
            "DELIVERY_UNKNOWN sin inicio de entrega");
        assertThrows(Exception.class, () -> jdbc.update(
            "UPDATE notifications SET delivery_started_at = created_at WHERE id = ?", p.notificationId()),
            "PENDING no conserva el marcador de inicio");
        assertThrows(Exception.class, () -> jdbc.update(
            "UPDATE notifications SET status = 'BOUNCED' WHERE id = ?", p.notificationId()));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(20, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
