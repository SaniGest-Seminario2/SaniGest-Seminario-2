package com.sanigest.notification.worker;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.sanigest.notification.config.properties.NotificationDeliveryProperties;
import com.sanigest.notification.config.properties.NotificationMailProperties;
import com.sanigest.notification.dtos.ClaimedNotification;
import com.sanigest.notification.dtos.EmailDeliveryResult;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.enums.failure.DecryptionFailure;
import com.sanigest.notification.enums.failure.MailDeliveryFailure;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.enums.status.NotificationStatus;
import com.sanigest.notification.enums.type.MailDeliveryMode;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.exceptions.MailDeliveryException;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.mail.EmailSender;
import com.sanigest.notification.metrics.NotificationDeliveryMetrics;
import com.sanigest.notification.policy.NotificationRetryPolicy;
import com.sanigest.notification.service.NotificationClaimService;
import com.sanigest.notification.service.NotificationDeliveryDataLoader;
import com.sanigest.notification.service.NotificationDeliveryStateService;
import com.sanigest.notification.service.NotificationPayloadCleanupService;
import com.sanigest.notification.support.DirectExecutorService;
import com.sanigest.notification.support.MutableClock;
import com.sanigest.notification.templates.renderer.NotificationRenderer;
import com.sanigest.notification.utils.registry.NotificationRendererRegistry;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.lang.reflect.Field;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;
import org.springframework.util.ClassUtils;

/**
 * §35: orchestration of the Delivery Worker with mock collaborators (without PostgreSQL, Kafka or SMTP). The renderer
 * registry is the real one with a test renderer for COMPANY_INVITATION/EMAIL; the retry policy is the real one with a
 * fixed jitter. Only dummy data (example.com) and a synthetic token.
 */
class NotificationDeliveryWorkerTest {

    static final Instant NOW = Instant.parse("2026-12-14T15:00:00Z");
    static final Instant EXPIRES = NOW.plus(Duration.ofHours(48));
    static final String RECIPIENT = "accountant@example.com";
    static final String SYNTHETIC_TOKEN = "SyntheticTokenForTests_0123456789abcdefghij";
    static final String LINK = "http://localhost:3000/invitations/accept#token=" + SYNTHETIC_TOKEN;

    MutableClock clock;
    SimpleMeterRegistry registry;
    NotificationClaimService claims;
    NotificationDeliveryStateService state;
    NotificationDeliveryDataLoader loader;
    EmailSender sender;
    StubRenderer renderer;
    UUID id;
    UUID claimId;
    ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(NOW);
        registry = new SimpleMeterRegistry();
        claims = mock(NotificationClaimService.class);
        state = mock(NotificationDeliveryStateService.class);
        loader = mock(NotificationDeliveryDataLoader.class);
        sender = mock(EmailSender.class);
        renderer = new StubRenderer();
        id = UUID.randomUUID();
        claimId = UUID.randomUUID();
        when(loader.load(id)).thenAnswer(invocation -> data(NotificationStatus.PROCESSING, claimId, EXPIRES));
        when(state.markDeliveryStarted(id, claimId)).thenReturn(true);
        when(state.markSent(eq(id), eq(claimId), any())).thenReturn(true);
        when(state.scheduleRetry(eq(id), eq(claimId), any(), anyString(), anyBoolean())).thenReturn(true);
        when(state.markFailed(eq(id), eq(claimId), anyString())).thenReturn(true);
        when(state.markExpired(eq(id), eq(claimId), anyString())).thenReturn(true);
        when(state.markDeliveryUnknown(eq(id), eq(claimId), anyString())).thenReturn(true);
        when(sender.send(any())).thenAnswer(invocation -> accepted());
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger("com.sanigest.notification")).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger("com.sanigest.notification")).detachAppender(logs);
    }

    // ---------- helpers ----------

    static NotificationDeliveryProperties props(int maxConcurrency, boolean retryAmbiguous) {
        return new NotificationDeliveryProperties(true, Duration.ofSeconds(2), 20, maxConcurrency, Duration.ofMinutes(2), 5,
            Duration.ofSeconds(5), Duration.ofMinutes(5), retryAmbiguous, Duration.ofSeconds(1), true,
            Duration.ofMinutes(5), 100);
    }

    static NotificationMailProperties mail(boolean enabled) {
        return new NotificationMailProperties(enabled, MailDeliveryMode.CAPTURE, "notifications@sanigest.local", "SaniGest",
            List.of("localhost", "127.0.0.1", "mailpit"));
    }

    NotificationDeliveryWorker worker() {
        return worker(props(3, false), mail(true), new DirectExecutorService());
    }

    NotificationDeliveryWorker worker(NotificationDeliveryProperties props, NotificationMailProperties mail,
                                      ExecutorService executor) {
        var metrics = new NotificationDeliveryMetrics(registry);
        return new NotificationDeliveryWorker(claims, state, new NotificationRetryPolicy(props, () -> 1.0), loader,
            new NotificationRendererRegistry(List.of(renderer)), sender, mail, props, metrics, clock, executor);
    }

    ClaimedNotification claimed(int attempts) {
        return claimed(attempts, EXPIRES);
    }

    ClaimedNotification claimed(int attempts, Instant expiresAt) {
        return new ClaimedNotification(id, claimId, NotificationType.COMPANY_INVITATION, NotificationChannel.EMAIL, attempts,
            NOW.plus(Duration.ofMinutes(2)), expiresAt, false);
    }

    NotificationDeliveryData data(NotificationStatus status, UUID currentClaim, Instant expiresAt) {
        return new NotificationDeliveryData(id, UUID.randomUUID(), "company-service", 42L, UUID.randomUUID().toString(),
            NotificationType.COMPANY_INVITATION, NotificationChannel.EMAIL, RECIPIENT, "company-invitation", 1, status,
            currentClaim, expiresAt, "{\"invitationId\":\"x\"}");
    }

    static RenderedEmail email(UUID notificationId) {
        return new RenderedEmail(notificationId, new TemplateIdentifier("company-invitation", 1, Locale.forLanguageTag("es-DO")),
            RECIPIENT, "Has sido invitado a Comercial del Caribe en SaniGest",
            "<!DOCTYPE html><html><body><a href=\"" + LINK + "\">Aceptar</a></body></html>", "Acepta: " + LINK + "\n");
    }

    EmailDeliveryResult accepted() {
        return new EmailDeliveryResult("<" + UUID.randomUUID() + "@sanigest.local>", clock.instant(), MailDeliveryMode.CAPTURE);
    }

    void process(ClaimedNotification claimedNotification) {
        worker().process(claimedNotification);
    }

    double counter(String name, String... tags) {
        var search = registry.find(name);
        if (tags.length > 0) {
            search = search.tags(tags);
        }
        var counter = search.counter();
        return counter == null ? 0 : counter.count();
    }

    void assertNoStateChange() {
        verify(state, never()).markSent(any(), any(), any());
        verify(state, never()).scheduleRetry(any(), any(), any(), any(), anyBoolean());
        verify(state, never()).markFailed(any(), any(), any());
        verify(state, never()).markExpired(any(), any(), any());
        verify(state, never()).markDeliveryUnknown(any(), any(), any());
    }

    /** Test renderer: it counts calls and can fail or run an action (e.g. moving the clock forward). */
    static final class StubRenderer implements NotificationRenderer {
        final AtomicInteger calls = new AtomicInteger();
        final List<UUID> claimIds = new ArrayList<>();
        BiFunction<NotificationDeliveryData, UUID, RenderedEmail> behavior =
            (delivery, claimId) -> email(delivery.notificationId());

        @Override public NotificationType supportedType() { return NotificationType.COMPANY_INVITATION; }
        @Override public NotificationChannel supportedChannel() { return NotificationChannel.EMAIL; }

        @Override
        public RenderedEmail render(NotificationDeliveryData notification, UUID claimId) {
            calls.incrementAndGet();
            claimIds.add(claimId);
            return behavior.apply(notification, claimId);
        }
    }

    // ---------- 1-7: successful flow ----------

    @Test
    void t01to07SuccessfulDeliveryRecordsSentOnlyAfterSmtpAcceptance() {
        process(claimed(1));

        InOrder order = inOrder(loader, state, sender);
        order.verify(loader).load(id);                                  // 3. payload retrieved
        order.verify(state).markDeliveryStarted(id, claimId);           // durable start before SMTP
        var sent = org.mockito.ArgumentCaptor.forClass(RenderedEmail.class);
        order.verify(sender).send(sent.capture());                      // 5. EmailSender
        order.verify(state).markSent(eq(id), eq(claimId), any());       // 6. SENT after the acceptance
        assertEquals(1, renderer.calls.get(), "2. COMPANY_INVITATION/EMAIL renderer selected");
        assertEquals(List.of(claimId), renderer.claimIds, "the renderer decrypts with the lease's claimId");
        assertEquals(RECIPIENT, sent.getValue().recipient(), "4. the rendered email arrives intact");
        assertTrue(sent.getValue().htmlBody().contains(LINK));
        verify(sender, times(1)).send(any());
        assertEquals(1, counter("sanigest.notification.delivery.sent"));
        assertNotNull(registry.find("sanigest.notification.delivery.duration").tag("outcome", "SENT").timer());
    }

    @Test
    void t07NoPrematureSentWhenSmtpDoesNotAccept() {
        when(sender.send(any())).thenThrow(new MailDeliveryException(MailDeliveryFailure.MAIL_CONNECTION_FAILED));
        process(claimed(1));
        verify(state, never()).markSent(any(), any(), any());
        assertEquals(0, counter("sanigest.notification.delivery.sent"));
    }

    // ---------- 8-9: invalid or stale claims ----------

    @Test
    void t08InvalidClaimIsDiscardedWithoutRenderingSendingOrWriting() {
        when(loader.load(id)).thenReturn(data(NotificationStatus.PENDING, null, EXPIRES));
        process(claimed(1));
        assertEquals(0, renderer.calls.get(), "it is neither decrypted nor rendered");
        verify(sender, never()).send(any());
        verify(state, never()).markDeliveryStarted(any(), any());
        assertNoStateChange();
        assertEquals(1, counter("sanigest.notification.delivery.stale"));
    }

    @Test
    void t09StaleClaimCannotStartDeliveryAndIsNotOverwritten() {
        when(loader.load(id)).thenReturn(data(NotificationStatus.PROCESSING, UUID.randomUUID(), EXPIRES));
        process(claimed(1));
        assertEquals(0, renderer.calls.get());

        reset(loader);
        when(loader.load(id)).thenAnswer(invocation -> data(NotificationStatus.PROCESSING, claimId, EXPIRES));
        when(state.markDeliveryStarted(id, claimId)).thenReturn(false); // lease lost between rendering and sending
        process(claimed(1));
        verify(sender, never()).send(any());
        assertNoStateChange();
        assertEquals(2, counter("sanigest.notification.delivery.stale"));
    }

    // ---------- 10-13: expiration ----------

    @Test
    void t10ExpiredClaimIsExpiredWithoutLoadingAnything() {
        clock.set(EXPIRES);
        process(claimed(1));
        verifyNoInteractions(loader, sender);
        verify(state).markExpired(id, claimId, NotificationRetryPolicy.NOTIFICATION_EXPIRED);
        assertEquals(1, counter("sanigest.notification.delivery.expired", "source", "WORKER"));
    }

    @Test
    void t11ExpirationDetectedBeforeDecrypting() {
        when(loader.load(id)).thenReturn(data(NotificationStatus.PROCESSING, claimId, NOW.minusSeconds(1)));
        process(claimed(1, NOW.plusSeconds(60)));
        assertEquals(0, renderer.calls.get(), "the renderer (and the decryption) is not invoked");
        verify(state).markExpired(id, claimId, NotificationRetryPolicy.NOTIFICATION_EXPIRED);
        verify(sender, never()).send(any());
    }

    @Test
    void t12ExpirationAfterRenderingPreventsSending() {
        renderer.behavior = (delivery, claimId) -> {
            clock.set(EXPIRES);
            return email(delivery.notificationId());
        };
        process(claimed(1));
        assertEquals(1, renderer.calls.get());
        verify(state, never()).markDeliveryStarted(any(), any());
        verify(sender, never()).send(any());
        verify(state).markExpired(id, claimId, NotificationRetryPolicy.NOTIFICATION_EXPIRED);
    }

    @Test
    void t13ExpirationRightBeforeSmtpPreventsSending() {
        when(state.markDeliveryStarted(id, claimId)).thenAnswer(invocation -> {
            clock.set(EXPIRES); // the conditional UPDATE rejects the start: expires_at <= now
            return false;
        });
        process(claimed(1));
        verify(sender, never()).send(any());
        verify(state).markExpired(id, claimId, NotificationRetryPolicy.NOTIFICATION_EXPIRED);
    }

    // ---------- 14-17: decryption and templates ----------

    void renderFails(RenderingFailure failure, boolean retryable, DecryptionFailure decryption) {
        renderer.behavior = (delivery, claimId) -> {
            throw new NotificationRenderingException(failure, retryable, decryption);
        };
    }

    @Test
    void t14DecryptionErrorFailsPermanently() {
        renderFails(RenderingFailure.INVITATION_DECRYPTION_FAILED, false, DecryptionFailure.INVALID_CIPHERTEXT);
        process(claimed(1));
        verify(state).markFailed(id, claimId, "INVITATION_DECRYPTION_FAILED:INVALID_CIPHERTEXT");
        verify(sender, never()).send(any());
        verify(state, never()).markDeliveryStarted(any(), any());
    }

    @Test
    void t15InvalidAuthenticationTagFailsWithoutRetry() {
        renderFails(RenderingFailure.INVITATION_DECRYPTION_FAILED, false, DecryptionFailure.INVALID_AUTHENTICATION_TAG);
        process(claimed(1));
        verify(state).markFailed(id, claimId, "INVITATION_DECRYPTION_FAILED:INVALID_AUTHENTICATION_TAG");
        verify(state, never()).scheduleRetry(any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void t16TemporarilyUnavailableKeyIsRetriedWithBackoff() {
        renderFails(RenderingFailure.INVITATION_DECRYPTION_FAILED, true, DecryptionFailure.KEY_PROVIDER_UNAVAILABLE);
        process(claimed(1));
        verify(state).scheduleRetry(id, claimId, NOW.plusSeconds(5),
            "INVITATION_DECRYPTION_FAILED:KEY_PROVIDER_UNAVAILABLE", false);
        verify(sender, never()).send(any());
        assertEquals(1, counter("sanigest.notification.delivery.retry", "reason", "INVITATION_DECRYPTION_FAILED"));
    }

    @Test
    void t17MissingTemplateFailsPermanently() {
        renderFails(RenderingFailure.TEMPLATE_NOT_FOUND, false, null);
        process(claimed(1));
        verify(state).markFailed(id, claimId, "TEMPLATE_NOT_FOUND");
    }

    @Test
    void unsupportedTypeOrChannelIsNotDecryptedNorSent() {
        var worker = new NotificationDeliveryWorker(claims, state, new NotificationRetryPolicy(props(3, false), () -> 1.0),
            loader, new NotificationRendererRegistry(List.of()), sender, mail(true), props(3, false),
            new NotificationDeliveryMetrics(registry), clock, new DirectExecutorService());
        worker.process(claimed(1));
        verify(state).markFailed(id, claimId, "UNSUPPORTED_NOTIFICATION_TYPE");
        verify(sender, never()).send(any());
        verify(state, never()).markDeliveryStarted(any(), any());
    }

    // ---------- 18-23: SMTP ----------

    void smtpFails(MailDeliveryFailure failure) {
        when(sender.send(any())).thenThrow(new MailDeliveryException(failure));
    }

    @Test
    void t18InvalidRecipientFails() {
        smtpFails(MailDeliveryFailure.INVALID_RECIPIENT);
        process(claimed(1));
        verify(state).markFailed(id, claimId, "INVALID_RECIPIENT");
    }

    @Test
    void t19MailpitDownSchedulesRetryWithBackoff() {
        smtpFails(MailDeliveryFailure.MAIL_CONNECTION_FAILED);
        process(claimed(2));
        verify(state).scheduleRetry(id, claimId, NOW.plusSeconds(10), "MAIL_CONNECTION_FAILED", false);
        verify(sender, times(1)).send(any());
    }

    @Test
    void t20TemporarySmtpRejectionIsRetried() {
        smtpFails(MailDeliveryFailure.MAIL_TEMPORARY_REJECTION);
        process(claimed(1));
        verify(state).scheduleRetry(id, claimId, NOW.plusSeconds(5), "MAIL_TEMPORARY_REJECTION", false);
    }

    @Test
    void t21PermanentSmtpRejectionFails() {
        smtpFails(MailDeliveryFailure.MAIL_PERMANENT_REJECTION);
        process(claimed(1));
        verify(state).markFailed(id, claimId, "MAIL_PERMANENT_REJECTION");
        verify(state, never()).scheduleRetry(any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void t22t25t26AmbiguousSmtpResultBecomesDeliveryUnknownWithoutResend() {
        smtpFails(MailDeliveryFailure.MAIL_DELIVERY_UNKNOWN);
        process(claimed(1));
        verify(state).markDeliveryUnknown(id, claimId, "MAIL_DELIVERY_UNKNOWN");
        verify(state, never()).scheduleRetry(any(), any(), any(), any(), anyBoolean());
        verify(state, never()).markFailed(any(), any(), any());
        verify(sender, times(1)).send(any());
        assertEquals(1, counter("sanigest.notification.delivery.unknown", "reason", "MAIL_DELIVERY_UNKNOWN"));
    }

    @Test
    void unexpectedSmtpErrorIsAmbiguousButUnexpectedPreSmtpErrorIsRetryable() {
        when(sender.send(any())).thenThrow(new IllegalStateException("boom"));
        process(claimed(1));
        verify(state).markDeliveryUnknown(id, claimId, "UNEXPECTED_DELIVERY_ERROR:IllegalStateException");

        renderer.behavior = (delivery, claimId) -> {
            throw new IllegalStateException("boom");
        };
        process(claimed(1));
        verify(state).scheduleRetry(id, claimId, NOW.plusSeconds(5), "UNEXPECTED_ERROR:IllegalStateException", false);
    }

    @Test
    void ambiguousResultIsRetriedOnlyWithExplicitPolicy() {
        smtpFails(MailDeliveryFailure.MAIL_DELIVERY_UNKNOWN);
        worker(props(3, true), mail(true), new DirectExecutorService()).process(claimed(1));
        verify(state).scheduleRetry(id, claimId, NOW.plusSeconds(5), "MAIL_DELIVERY_UNKNOWN", false);
        verify(state, never()).markDeliveryUnknown(any(), any(), any());
    }

    @Test
    void t23ExhaustedAttemptsFail() {
        smtpFails(MailDeliveryFailure.MAIL_CONNECTION_TIMEOUT);
        process(claimed(5));
        verify(state).markFailed(id, claimId, "MAX_ATTEMPTS_EXCEEDED:MAIL_CONNECTION_TIMEOUT");
    }

    @Test
    void transientFailureWhoseRetryWouldBeTooLateExpiresNow() {
        smtpFails(MailDeliveryFailure.MAIL_CONNECTION_FAILED);
        process(claimed(1, NOW.plusSeconds(3)));
        verify(state).markExpired(id, claimId, NotificationRetryPolicy.EXPIRES_BEFORE_RETRY);
        verify(state, never()).scheduleRetry(any(), any(), any(), any(), anyBoolean());
    }

    // ---------- 24: PostgreSQL after the acceptance ----------

    @Test
    void t24DatabaseFailureAfterSmtpAcceptanceDoesNotResendNorGuess() {
        when(state.markSent(eq(id), eq(claimId), any())).thenThrow(new org.springframework.dao.QueryTimeoutException("x"));
        process(claimed(1));
        verify(sender, times(1)).send(any());
        verify(state, never()).scheduleRetry(any(), any(), any(), any(), anyBoolean());
        verify(state, never()).markFailed(any(), any(), any());
        verify(state, never()).markDeliveryUnknown(any(), any(), any());
        assertNotNull(registry.find("sanigest.notification.delivery.duration").tag("outcome", "SENT_UNRECORDED").timer(),
            "the recorded delivery start will move the notification to DELIVERY_UNKNOWN when the lease expires");
    }

    @Test
    void lateAcceptanceOfALostClaimKeepsCurrentStateAndRecordsEvidence() {
        when(state.markSent(eq(id), eq(claimId), any())).thenReturn(false);
        when(state.recordLateAcceptance(eq(id), any())).thenReturn(true);
        process(claimed(1));
        verify(state).recordLateAcceptance(eq(id), any());
        assertNoStateChangeExceptSent();
        assertEquals(1, counter("sanigest.notification.delivery.stale"));
    }

    void assertNoStateChangeExceptSent() {
        verify(state, never()).scheduleRetry(any(), any(), any(), any(), anyBoolean());
        verify(state, never()).markFailed(any(), any(), any());
        verify(state, never()).markDeliveryUnknown(any(), any(), any());
    }

    @Test
    void failureToRecordDeliveryStartNeverSends() {
        when(state.markDeliveryStarted(id, claimId)).thenThrow(new org.springframework.dao.QueryTimeoutException("x"));
        process(claimed(1));
        verify(sender, never()).send(any());
        verify(state).scheduleRetry(eq(id), eq(claimId), any(), eq("DELIVERY_START_NOT_RECORDED:QueryTimeoutException"),
            eq(false));
    }

    // ---------- 27-28: configuration ----------

    @Test
    void t27DisabledMailNeverClaims() {
        var worker = worker(props(3, false), mail(false), new DirectExecutorService());
        assertEquals(0, worker.processAvailableNotifications());
        verifyNoInteractions(claims, sender);
    }

    @Test
    void t28DisabledEmailSenderRefundsTheAttemptAndNeverFails() {
        smtpFails(MailDeliveryFailure.MAIL_DISABLED);
        process(claimed(5));
        verify(state).scheduleRetry(id, claimId, NOW.plus(Duration.ofMinutes(5)), "MAIL_DISABLED", true);
        verify(state, never()).markFailed(any(), any(), any());
    }

    // ---------- 29: bounded concurrency ----------

    @Test
    void t29NeverClaimsMoreThanTheFreeCapacity() throws Exception {
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(3);
        var concurrent = new AtomicInteger();
        var maxConcurrent = new AtomicInteger();
        when(sender.send(any())).thenAnswer(invocation -> {
            maxConcurrent.accumulateAndGet(concurrent.incrementAndGet(), Math::max);
            started.countDown();
            release.await(10, TimeUnit.SECONDS);
            concurrent.decrementAndGet();
            return accepted();
        });
        var ids = new ArrayList<ClaimedNotification>();
        when(claims.claimAvailableNotifications(anyInt())).thenAnswer(invocation -> {
            int limit = invocation.getArgument(0);
            var batch = new ArrayList<ClaimedNotification>();
            for (int i = 0; i < limit; i++) {
                UUID otherNotificationId = UUID.randomUUID();
                UUID otherClaimId = UUID.randomUUID();
                when(loader.load(otherNotificationId))
                    .thenReturn(new NotificationDeliveryData(otherNotificationId, UUID.randomUUID(), "company-service",
                    42L, "ref", NotificationType.COMPANY_INVITATION, NotificationChannel.EMAIL, RECIPIENT,
                    "company-invitation", 1, NotificationStatus.PROCESSING, otherClaimId, EXPIRES, "{}"));
                when(state.markDeliveryStarted(otherNotificationId, otherClaimId)).thenReturn(true);
                when(state.markSent(eq(otherNotificationId), eq(otherClaimId), any())).thenReturn(true);
                batch.add(new ClaimedNotification(otherNotificationId, otherClaimId,
                    NotificationType.COMPANY_INVITATION, NotificationChannel.EMAIL,
                    1, NOW.plusSeconds(120), EXPIRES, false));
            }
            ids.addAll(batch);
            return batch;
        });
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            var worker = worker(props(3, false), mail(true), pool);
            assertEquals(3, worker.processAvailableNotifications(), "batch-size 20 but only 3 slots");
            verify(claims).claimAvailableNotifications(3);
            assertTrue(started.await(10, TimeUnit.SECONDS));
            assertEquals(3, worker.inFlight());
            assertEquals(0, worker.processAvailableNotifications(), "without free slots nothing is claimed");
            verify(claims, times(1)).claimAvailableNotifications(anyInt());

            release.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
            assertEquals(3, maxConcurrent.get());
            assertEquals(0, worker.inFlight(), "the slots are released");
            assertEquals(3, ids.size());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void shutdownStopsNewClaimsAndRejectedWorkIsLeftForLeaseRecovery() {
        var worker = worker();
        worker.stop();
        assertFalse(worker.isRunning());
        assertFalse(worker.acceptingWork());
        assertEquals(0, worker.processAvailableNotifications());
        verifyNoInteractions(claims);
    }

    @Test
    void databaseOutageDuringClaimDoesNotPropagateNorLeakSlots() {
        when(claims.claimAvailableNotifications(anyInt())).thenThrow(new org.springframework.dao.QueryTimeoutException("x"));
        var worker = worker();
        assertEquals(0, worker.processAvailableNotifications());
        assertEquals(0, worker.inFlight());
    }

    // ---------- 30: secrets ----------

    @Test
    void t30NoSecretsInLogsOrModels() {
        process(claimed(1));                                            // success
        smtpFails(MailDeliveryFailure.MAIL_DELIVERY_UNKNOWN);
        process(claimed(1));                                            // ambiguous
        renderFails(RenderingFailure.INVITATION_DECRYPTION_FAILED, false, DecryptionFailure.INVALID_AUTHENTICATION_TAG);
        process(claimed(1));                                            // decryption failure

        assertFalse(logs.list.isEmpty());
        for (ILoggingEvent event : logs.list) {
            String line = event.getFormattedMessage();
            for (String secret : List.of(SYNTHETIC_TOKEN, RECIPIENT, LINK, "Comercial del Caribe")) {
                assertFalse(line.contains(secret), "sensitive data in log: " + line);
            }
            assertNull(event.getThrowableProxy(), "no traces that could quote content");
        }
        String model = claimed(1).toString();
        assertFalse(model.contains(RECIPIENT));
        registry.getMeters().forEach(meter -> meter.getId().getTags().forEach(tag -> {
            assertFalse(tag.getValue().contains(id.toString()), "no identifiers as tags");
            assertFalse(tag.getValue().contains("@"), "no emails as tags");
        }));
    }

    // ---------- 31: cleanup (the status service does it in the same transaction) ----------

    @Test
    void t31StateServiceClearsProtectedDataTogetherWithSentAndExpired() {
        var notifications = mock(com.sanigest.notification.repository.NotificationRepository.class);
        var payloads = mock(com.sanigest.notification.repository.NotificationPayloadRepository.class);
        var service = new NotificationDeliveryStateService(notifications, payloads, clock);
        when(notifications.markSent(eq(id), eq(claimId), any(), any(), any())).thenReturn(true);
        when(notifications.markExpired(eq(id), eq(claimId), any(), any())).thenReturn(true);

        assertTrue(service.markSent(id, claimId, accepted()));
        assertTrue(service.markExpired(id, claimId, "NOTIFICATION_EXPIRED"));
        verify(payloads, times(2)).clearProtectedData(eq(id), any());

        when(notifications.markSent(eq(id), eq(claimId), any(), any(), any())).thenReturn(false);
        assertFalse(service.markSent(id, claimId, accepted()));
        verify(payloads, times(2)).clearProtectedData(eq(id), any());

        when(notifications.markFailed(eq(id), eq(claimId), any(), any())).thenReturn(true);
        when(notifications.markDeliveryUnknown(eq(id), eq(claimId), any(), any())).thenReturn(true);
        service.markFailed(id, claimId, "X");
        service.markDeliveryUnknown(id, claimId, "MAIL_DELIVERY_UNKNOWN");
        verify(payloads, times(2)).clearProtectedData(eq(id), any());   // it is kept until the invitation expires
    }

    @Test
    void errorCodesAndMessageIdsAreSanitized() {
        assertEquals("MAIL_CONNECTION_FAILED", NotificationDeliveryStateService.sanitize("MAIL_CONNECTION_FAILED"));
        assertEquals("UNKNOWN_ERROR", NotificationDeliveryStateService.sanitize("550 rejected ana@example.com"));
        assertEquals("UNKNOWN_ERROR", NotificationDeliveryStateService.sanitize("x".repeat(101)));
        assertEquals("UNKNOWN_ERROR", NotificationDeliveryStateService.sanitize(null));
        assertNull(NotificationDeliveryStateService.messageId("<a b@c>"));
        assertEquals("<1f0e@sanigest.local>", NotificationDeliveryStateService.messageId("<1f0e@sanigest.local>"));
    }

    // ---------- 32-33: without effects on Company Service ----------

    @Test
    void t32t33WorkerCannotCreateMembershipsNorTouchCompanyInvitations() {
        assertFalse(ClassUtils.isPresent("com.sanigest.company.service.CompanyInvitationService", null));
        assertFalse(ClassUtils.isPresent("com.sanigest.company.entity.CompanyMembership", null));
        for (Class<?> type : List.of(NotificationDeliveryWorker.class, NotificationClaimService.class,
            NotificationDeliveryStateService.class, NotificationPayloadCleanupService.class)) {
            for (Field field : type.getDeclaredFields()) {
                String name = field.getType().getName();
                assertTrue(field.getType().isPrimitive() || name.startsWith("com.sanigest.notification") || name.startsWith("java.")
                    || name.startsWith("org.slf4j") || name.startsWith("io.micrometer"), type.getSimpleName() + "." + field.getName());
                assertFalse(name.toLowerCase(Locale.ROOT).contains("company"), name);
                assertFalse(name.toLowerCase(Locale.ROOT).contains("grpc") || name.toLowerCase(Locale.ROOT).contains("kafka"), name);
            }
        }
    }
}
