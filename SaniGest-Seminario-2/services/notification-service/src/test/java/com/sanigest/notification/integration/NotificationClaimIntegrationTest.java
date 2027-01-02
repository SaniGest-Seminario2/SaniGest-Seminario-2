package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.sanigest.notification.config.properties.NotificationDeliveryProperties;
import com.sanigest.notification.dtos.ClaimedNotification;
import com.sanigest.notification.dtos.EmailDeliveryResult;
import com.sanigest.notification.enums.status.InboxProcessingResult;
import com.sanigest.notification.enums.type.MailDeliveryMode;
import com.sanigest.notification.messaging.validation.EventValidator;
import com.sanigest.notification.metrics.NotificationDeliveryMetrics;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.service.NotificationClaimService;
import com.sanigest.notification.service.NotificationDeliveryStateService;
import com.sanigest.notification.service.NotificationPayloadCleanupService;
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
 * §36: claiming, leases, fencing tokens, recovery and cleanup against a real PostgreSQL 17 (Testcontainers). The
 * notifications are created through the Inbox's real path. Time is controlled by a {@link MutableClock}: leases and
 * invitations expire without waiting. Without SMTP: the acceptance is simulated with an {@link EmailDeliveryResult}
 * (the tests with Mailpit are in {@link NotificationDeliveryIntegrationTest}). The worker and the scheduled cleanup are
 * disabled (test profile): each step is run explicitly.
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
    @Autowired TransactionTemplate transactions;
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

    // ---------- helpers ----------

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
        var persisted = persist();
        ClaimedNotification claimedNotification = claimOne();

        // Read outside any transaction: the claim is already committed before any SMTP.
        Map<String, Object> storedRow = row(persisted.notificationId());
        assertEquals("PROCESSING", storedRow.get("status"));
        assertEquals(claimedNotification.claimId(), storedRow.get("claim_id"));
        assertEquals(claims.workerId(), storedRow.get("locked_by"));
        assertTrue(claims.workerId().matches("[A-Za-z0-9._-]+-\\d+-[0-9a-f]{8}"), claims.workerId());
        assertEquals(micros(START.plus(properties.leaseDuration())), instant(storedRow.get("locked_until")));
        assertEquals(1, storedRow.get("attempts"));
        assertNull(storedRow.get("delivery_started_at"));
        assertEquals(persisted.notificationId(), claimedNotification.notificationId());
        assertEquals(1, claimedNotification.attempts());
        assertFalse(claimedNotification.reclaimedAfterLeaseExpiry());
        assertTrue(hasProtectedData(persisted.notificationId()), "the material stays available for sending");
        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "with a current lease it is not claimed again");
    }

    // ---------- TC-02 ----------

    @Test
    void tc02RowLockedByAnotherTransactionIsSkippedNotClaimedTwice() throws Exception {
        var persisted = persist();
        var other = new NotificationClaimService(notifications, payloads, properties, metrics, CLOCK, "worker-b");
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<List<ClaimedNotification>> claimedNotifications =
                pool.submit(() -> transactions.execute(transaction -> {
                List<ClaimedNotification> claimed = other.claimAvailableNotifications(5);
                locked.countDown();
                await(release);
                return claimed; // commit on exit
            }));
            assertTrue(locked.await(10, TimeUnit.SECONDS));
            assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "SKIP LOCKED: the locked row is skipped");
            release.countDown();
            assertEquals(1, claimedNotifications.get(10, TimeUnit.SECONDS).size());
            assertEquals("worker-b", row(persisted.notificationId()).get("locked_by"));
            assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "after the commit, the current lease protects it");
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
            for (int worker = 0; worker < workers; worker++) {
                var service = new NotificationClaimService(notifications, payloads, properties, metrics, CLOCK,
                    "worker-" + worker);
                Callable<List<ClaimedNotification>> task = () -> {
                    await(start);
                    List<ClaimedNotification> mine = new ArrayList<>();
                    List<ClaimedNotification> batch;
                    do {
                        batch = transactions.execute(transaction -> service.claimAvailableNotifications(3));
                        mine.addAll(batch);
                    } while (!batch.isEmpty());
                    return mine;
                };
                futures.add(pool.submit(task));
            }
            start.countDown();
            List<UUID> all = Collections.synchronizedList(new ArrayList<>());
            Set<UUID> claimIds = new HashSet<>();
            for (var future : futures) {
                for (ClaimedNotification claimedNotification : future.get(60, TimeUnit.SECONDS)) {
                    all.add(claimedNotification.notificationId());
                    claimIds.add(claimedNotification.claimId());
                }
            }
            assertEquals(total, all.size(), "all claimed exactly once");
            assertEquals(total, new HashSet<>(all).size(), "none duplicated");
            assertEquals(total, claimIds.size(), "unique claimId per claim");
            assertEquals(total, jdbc.queryForObject(
                "SELECT count(*) FROM notifications WHERE status = 'PROCESSING' AND attempts = 1", Integer.class));
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------- TC-03 ----------

    @Test
    void tc03StaleWorkerCannotOverwriteANewerClaim() {
        var persisted = persist();
        ClaimedNotification first = claimOne();
        expireLease();
        ClaimedNotification second = claimOne();

        assertNotEquals(first.claimId(), second.claimId());
        assertTrue(second.reclaimedAfterLeaseExpiry());
        assertEquals(2, second.attempts());
        assertFalse(state.markDeliveryStarted(persisted.notificationId(), first.claimId()));
        assertFalse(state.markSent(persisted.notificationId(), first.claimId(), accepted()));
        assertFalse(state.scheduleRetry(persisted.notificationId(), first.claimId(), CLOCK.instant(), "X", false));
        assertFalse(state.markFailed(persisted.notificationId(), first.claimId(), "X"));
        assertFalse(state.markExpired(persisted.notificationId(), first.claimId(), "X"));
        assertFalse(state.markDeliveryUnknown(persisted.notificationId(), first.claimId(), "X"));

        Map<String, Object> storedRow = row(persisted.notificationId());
        assertEquals("PROCESSING", storedRow.get("status"));
        assertEquals(second.claimId(), storedRow.get("claim_id"));
        assertTrue(hasProtectedData(persisted.notificationId()));
        assertTrue(state.markDeliveryStarted(persisted.notificationId(), second.claimId()), "the current claim can");
    }

    // ---------- TC-04 / TC-10 ----------

    @Test
    void tc04tc10SentRecordsAcceptanceReleasesLeaseClearsSecretAndIsNeverReclaimed() {
        var persisted = persist();
        ClaimedNotification claimedNotification = claimOne();
        assertTrue(state.markDeliveryStarted(persisted.notificationId(), claimedNotification.claimId()));
        CLOCK.advance(Duration.ofSeconds(2));
        EmailDeliveryResult result = accepted();
        assertTrue(state.markSent(persisted.notificationId(), claimedNotification.claimId(), result));

        Map<String, Object> storedRow = row(persisted.notificationId());
        assertEquals("SENT", storedRow.get("status"));
        assertEquals(micros(result.acceptedAt()), instant(storedRow.get("sent_at")));
        assertEquals(result.messageId(), storedRow.get("smtp_message_id"));
        assertNull(storedRow.get("locked_by"));
        assertNull(storedRow.get("locked_until"));
        assertNull(storedRow.get("claim_id"));
        assertNull(storedRow.get("last_error_code"));
        assertNotNull(storedRow.get("delivery_started_at"), "sending traceability");
        assertFalse(hasProtectedData(persisted.notificationId()), "encrypted material removed in the same transaction");
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM notification_payloads WHERE template_data IS NOT NULL",
            Integer.class), "the template data and the row are kept");

        // TC-10
        CLOCK.advance(Duration.ofDays(30));
        claims.recoverAbandoned();
        assertTrue(claims.claimAvailableNotifications(5).isEmpty());
        assertEquals("SENT", status(persisted.notificationId()),
            "SENT never goes back to PENDING nor moves to EXPIRED");
        assertFalse(state.scheduleRetry(persisted.notificationId(), claimedNotification.claimId(), CLOCK.instant(), "X",
            false));
        assertEquals("SENT", status(persisted.notificationId()));
    }

    // ---------- TC-05 ----------

    @Test
    void tc05SentAndSecretCleanupCommitTogetherOrNotAtAll() {
        var persisted = persist();
        ClaimedNotification claimedNotification = claimOne();
        assertTrue(state.markDeliveryStarted(persisted.notificationId(), claimedNotification.claimId()));
        doThrow(new DataAccessResourceFailureException("simulado")).when(payloads).clearProtectedData(any(), any());

        assertThrows(DataAccessResourceFailureException.class,
            () -> state.markSent(persisted.notificationId(), claimedNotification.claimId(), accepted()));

        Map<String, Object> storedRow = row(persisted.notificationId());
        assertEquals("PROCESSING", storedRow.get("status"), "SENT rolled back together with the cleanup");
        assertNull(storedRow.get("sent_at"));
        assertEquals(claimedNotification.claimId(), storedRow.get("claim_id"));
        assertTrue(hasProtectedData(persisted.notificationId()), "material intact: nothing was half committed");
        // PostgreSQL's rollback does not undo the accepted email: when the lease expires it becomes DELIVERY_UNKNOWN.
        reset(payloads);
        expireLease();
        claims.recoverAbandoned();
        assertEquals("DELIVERY_UNKNOWN", status(persisted.notificationId()));
    }

    // ---------- TC-06 ----------

    @Test
    void tc06RecoverableFailureReschedulesKeepingAttemptsAndSecret() {
        var persisted = persist();
        ClaimedNotification claimedNotification = claimOne();
        assertTrue(state.markDeliveryStarted(persisted.notificationId(), claimedNotification.claimId()));
        Instant next = CLOCK.instant().plusSeconds(5);
        assertTrue(state.scheduleRetry(persisted.notificationId(), claimedNotification.claimId(), next,
            "MAIL_CONNECTION_FAILED", false));

        Map<String, Object> storedRow = row(persisted.notificationId());
        assertEquals("PENDING", storedRow.get("status"));
        assertEquals(micros(next), instant(storedRow.get("next_attempt_at")));
        assertEquals(1, storedRow.get("attempts"));
        assertEquals("MAIL_CONNECTION_FAILED", storedRow.get("last_error_code"));
        assertNull(storedRow.get("claim_id"));
        assertNull(storedRow.get("locked_until"));
        assertNull(storedRow.get("delivery_started_at"), "certain non-acceptance: the marker is reset");
        assertTrue(hasProtectedData(persisted.notificationId()), "available for the next attempt");

        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "respects next_attempt_at");
        CLOCK.advance(Duration.ofSeconds(5));
        assertEquals(2, claimOne().attempts(), "one attempt per claim, no double increment");
    }

    @Test
    void configurationDecisionRefundsTheAttempt() {
        var persisted = persist();
        ClaimedNotification claimedNotification = claimOne();
        assertTrue(state.scheduleRetry(persisted.notificationId(), claimedNotification.claimId(),
            CLOCK.instant().plusSeconds(300), "MAIL_DISABLED", true));
        assertEquals(0, row(persisted.notificationId()).get("attempts"));
    }

    // ---------- TC-07 ----------

    @Test
    void tc07LeaseExpiredBeforeSmtpIsRecoveredWithANewClaim() {
        var persisted = persist();
        ClaimedNotification abandoned = claimOne();
        expireLease();
        var result = claims.recoverAbandoned();
        assertEquals(0, result.unknown());
        assertEquals("PROCESSING", status(persisted.notificationId()),
            "recovery does not touch it: the worker claims it again");

        ClaimedNotification recovered = claimOne();
        assertTrue(recovered.reclaimedAfterLeaseExpiry());
        assertNotEquals(abandoned.claimId(), recovered.claimId());
        assertEquals(2, recovered.attempts());
    }

    @Test
    void scenarioDAbandonedClaimsExhaustAttemptsAndFail() {
        var persisted = persist();
        for (int i = 1; i <= properties.maxAttempts(); i++) {
            assertEquals(i, claimOne().attempts());
            expireLease();
        }
        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "without attempts left it is not claimed");
        assertEquals(1, claims.recoverAbandoned().failed());
        Map<String, Object> storedRow = row(persisted.notificationId());
        assertEquals("FAILED", storedRow.get("status"));
        assertEquals("LEASE_EXPIRED_MAX_ATTEMPTS", storedRow.get("last_error_code"));
        assertNull(storedRow.get("claim_id"), "it never stays PROCESSING indefinitely");
    }

    // ---------- TC-08 ----------

    @Test
    void tc08LeaseExpiredAfterSmtpStartBecomesDeliveryUnknownAndIsNotResent() {
        var persisted = persist();
        ClaimedNotification claimedNotification = claimOne();
        assertTrue(state.markDeliveryStarted(persisted.notificationId(), claimedNotification.claimId()));
        expireLease();

        assertEquals(1, claims.recoverAbandoned().unknown());
        Map<String, Object> storedRow = row(persisted.notificationId());
        assertEquals("DELIVERY_UNKNOWN", storedRow.get("status"));
        assertEquals("LEASE_EXPIRED_AFTER_DELIVERY_START", storedRow.get("last_error_code"));
        assertNotNull(storedRow.get("delivery_started_at"));
        assertNull(storedRow.get("claim_id"));
        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "no automatic resend");
        assertTrue(hasProtectedData(persisted.notificationId()), "kept only until the invitation expires");

        // Late response of the old worker: it does not change the status, it leaves sanitized evidence.
        EmailDeliveryResult late = accepted();
        assertFalse(state.markSent(persisted.notificationId(), claimedNotification.claimId(), late));
        assertTrue(state.recordLateAcceptance(persisted.notificationId(), late));
        storedRow = row(persisted.notificationId());
        assertEquals("DELIVERY_UNKNOWN", storedRow.get("status"));
        assertEquals(late.messageId(), storedRow.get("smtp_message_id"));
        assertEquals("LATE_SMTP_ACCEPTANCE", storedRow.get("last_error_code"));

        // When the invitation expires the secret is deleted even if the result is still unknown.
        CLOCK.advance(Duration.ofHours(49));
        claims.recoverAbandoned();
        assertEquals("DELIVERY_UNKNOWN", status(persisted.notificationId()), "the expiry does not hide the ambiguity");
        assertEquals(1, cleanup.clearRetiredSecrets());
        assertFalse(hasProtectedData(persisted.notificationId()));
    }

    @Test
    void ambiguousAbandonedDeliveryIsRequeuedOnlyWithExplicitPolicy() {
        var persisted = persist();
        ClaimedNotification claimedNotification = claimOne();
        assertTrue(state.markDeliveryStarted(persisted.notificationId(), claimedNotification.claimId()));
        expireLease();
        var optIn = new NotificationDeliveryProperties(true, properties.pollInterval(), properties.batchSize(),
            properties.maxConcurrency(), properties.leaseDuration(), properties.maxAttempts(), properties.initialBackoff(),
            properties.maxBackoff(), true, properties.shutdownTimeout(), false, properties.cleanupInterval(),
            properties.cleanupBatchSize());
        var service = new NotificationClaimService(notifications, payloads, optIn, metrics, CLOCK, "worker-opt-in");
        assertEquals(1, transactions.execute(transaction -> service.recoverAbandoned()).requeued());
        Map<String, Object> storedRow = row(persisted.notificationId());
        assertEquals("PENDING", storedRow.get("status"));
        assertNull(storedRow.get("delivery_started_at"));
    }

    // ---------- TC-09 ----------

    @Test
    void tc09ExpiredInvitationsAreExpiredWithoutSendingAndTheirSecretRemoved() {
        var pending = persist(Duration.ofHours(1));
        var abandoned = persist(Duration.ofHours(1));
        transactions.executeWithoutResult(transaction ->
            jdbc.update("UPDATE notifications SET next_attempt_at = ? WHERE id = ?",
            java.sql.Timestamp.from(START.plusSeconds(600)), pending.notificationId()));
        ClaimedNotification claimedNotification = claimOne();
        assertEquals(abandoned.notificationId(), claimedNotification.notificationId());
        CLOCK.advance(Duration.ofHours(1));

        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "expired ones are not claimed");
        assertEquals(2, claims.recoverAbandoned().expired());
        for (UUID id : List.of(pending.notificationId(), abandoned.notificationId())) {
            Map<String, Object> storedRow = row(id);
            assertEquals("EXPIRED", storedRow.get("status"));
            assertNull(storedRow.get("sent_at"));
            assertNull(storedRow.get("claim_id"));
            assertFalse(hasProtectedData(id), "secret removed");
        }
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM inbox_events WHERE status = 'PROCESSED'", Integer.class),
            "history and deduplication kept");
        assertFalse(state.markExpired(abandoned.notificationId(), claimedNotification.claimId(), "X"));
    }

    // ---------- TC-11 ----------

    @Test
    void tc11ReplayAfterSentAndCleanupCreatesNothingAndDoesNotRestartDelivery() {
        var persisted = persist();
        ClaimedNotification claimedNotification = claimOne();
        assertTrue(state.markDeliveryStarted(persisted.notificationId(), claimedNotification.claimId()));
        assertTrue(state.markSent(persisted.notificationId(), claimedNotification.claimId(), accepted()));
        assertFalse(hasProtectedData(persisted.notificationId()));

        CLOCK.advance(Duration.ofMinutes(10));
        assertEquals(InboxProcessingResult.DUPLICATE,
            InboxDeliveries.deliver(validator, inbox, persisted.fixture().json(), CLOCK.instant()));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM notifications", Integer.class));
        assertFalse(hasProtectedData(persisted.notificationId()), "the payload is not rebuilt");
        Map<String, Object> storedRow = row(persisted.notificationId());
        assertEquals("SENT", storedRow.get("status"));
        assertEquals(1, storedRow.get("attempts"));
        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "the delivery is not restarted");
    }

    // ---------- TC-12 ----------

    @Test
    void tc12DatabaseFailureAfterSmtpAcceptanceIsRecognisedAsAmbiguous() {
        var persisted = persist();
        ClaimedNotification claimedNotification = claimOne();
        assertTrue(state.markDeliveryStarted(persisted.notificationId(), claimedNotification.claimId()));
        doThrow(new DataAccessResourceFailureException("simulado"))
            .when(notifications).markSent(any(), any(), any(), any(), any());

        assertThrows(DataAccessResourceFailureException.class,
            () -> state.markSent(persisted.notificationId(), claimedNotification.claimId(), accepted()));
        reset(notifications);

        Map<String, Object> storedRow = row(persisted.notificationId());
        assertEquals("PROCESSING", storedRow.get("status"));
        assertNotNull(storedRow.get("delivery_started_at"), "enough state to recognize the ambiguity");
        expireLease();
        claims.recoverAbandoned();
        assertEquals("DELIVERY_UNKNOWN", status(persisted.notificationId()));
        assertTrue(claims.claimAvailableNotifications(5).isEmpty(), "no automatic resend");
    }

    // ---------- cleanup and schema ----------

    @Test
    void cleanupKeepsSecretsWhileUsefulAndNeverDeletesHistory() {
        var failed = persist();
        var pending = persist();
        ClaimedNotification claimedNotification = claims.claimAvailableNotifications(1).get(0);
        UUID failedId = claimedNotification.notificationId();
        UUID pendingId = failedId.equals(failed.notificationId()) ? pending.notificationId() : failed.notificationId();
        assertTrue(state.markFailed(failedId, claimedNotification.claimId(), "MAIL_PERMANENT_REJECTION"));

        assertEquals(0, cleanup.clearRetiredSecrets(), "current FAILED and PENDING keep the material");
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
        var persisted = persist();
        assertThrows(Exception.class, () -> jdbc.update(
            "UPDATE notifications SET status = 'DELIVERY_UNKNOWN' WHERE id = ?", persisted.notificationId()),
            "DELIVERY_UNKNOWN without a delivery start");
        assertThrows(Exception.class, () -> jdbc.update(
            "UPDATE notifications SET delivery_started_at = created_at WHERE id = ?", persisted.notificationId()),
            "PENDING does not keep the start marker");
        assertThrows(Exception.class, () -> jdbc.update(
            "UPDATE notifications SET status = 'BOUNCED' WHERE id = ?", persisted.notificationId()));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(20, TimeUnit.SECONDS));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
