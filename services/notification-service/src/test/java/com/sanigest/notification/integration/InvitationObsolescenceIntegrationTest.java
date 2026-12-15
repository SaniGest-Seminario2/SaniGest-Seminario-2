package com.sanigest.notification.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sanigest.contract.company.event.CompanyInvitationClosedEvent;
import com.sanigest.notification.dtos.ClaimedNotification;
import com.sanigest.notification.enums.InboxProcessingResult;
import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.messaging.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.repository.InvitationObsolescenceRepository;
import com.sanigest.notification.repository.NotificationRepository;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.support.InvitationEventFixtures;
import com.sanigest.notification.security.EventFingerprint;
import com.sanigest.notification.validation.EventValidator;
import com.sanigest.notification.exceptions.InvalidEventException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Obsolescencia de correos de invitación contra PostgreSQL: cierre (revocar/aceptar/rechazar), supersesión por
 * reenvío en cualquier orden de llegada, y la carrera entre cancelar y el inicio de SMTP del worker.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
// Contenedor por clase: el contexto no debe sobrevivir a su base de datos (ver BUG-TEST-004 en company-service).
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class InvitationObsolescenceIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    static final String TOPIC = "company.invitation.delivery.v1";
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final AtomicLong OFFSETS = new AtomicLong();

    @Autowired EventValidator validator;
    @Autowired InboxEventService inbox;
    @Autowired NotificationRepository notifications;
    @Autowired JdbcTemplate jdbc;
    @Autowired Clock clock;
    @Autowired TransactionTemplate tx;

    private final ExecutorService pool = Executors.newFixedThreadPool(4);

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE inbox_events, rejected_kafka_messages, notification_payloads, notifications, "
            + "invitation_closures");
    }

    @AfterEach
    void shutdown() {
        pool.shutdownNow();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private InboxProcessingResult deliver(String json) {
        var metadata = new KafkaRecordMetadata(CompanyInvitationKafkaConsumer.CONSUMER_NAME, TOPIC, 0,
            OFFSETS.incrementAndGet(), now(), now(), EventFingerprint.sha256Hex(json),
            json.getBytes(StandardCharsets.UTF_8).length);
        return inbox.process(validator.validate(json, null), metadata);
    }

    private InvitationEventFixtures.Fixture created(UUID invitationId, Instant expiresAt) {
        return InvitationEventFixtures.valid(UUID.randomUUID(), invitationId, 42L, "ana@example.com", "CASHIER",
            now().minusSeconds(60), expiresAt, InvitationEventFixtures.TEST_KEY_ID, InvitationEventFixtures.TEST_KEY);
    }

    private static String closed(UUID invitationId, CompanyInvitationClosedEvent.Reason reason, Instant at) {
        return JSON.writeValueAsString(CompanyInvitationClosedEvent.of(UUID.randomUUID(), at,
            new CompanyInvitationClosedEvent.Data(invitationId, 42L, reason)));
    }

    private record Row(String status, String code, boolean hasPayload) {}

    private Row row(UUID sourceEventId) {
        return jdbc.queryForObject("""
            SELECT n.status, n.last_error_code, (p.notification_id IS NOT NULL) AS has_payload
            FROM notifications n LEFT JOIN notification_payloads p ON p.notification_id = n.id
            WHERE n.source_event_id = ?
            """, (rs, i) -> new Row(rs.getString(1), rs.getString(2), rs.getBoolean(3)), sourceEventId);
    }

    private ClaimedNotification claimOne() {
        List<ClaimedNotification> claimed = claim(1);
        assertEquals(1, claimed.size(), "una notificación reclamada");
        return claimed.getFirst();
    }

    @Test
    void closingCancelsPendingMailAndRecordsTheClosure() {
        UUID invitation = UUID.randomUUID();
        var first = created(invitation, now().plus(Duration.ofHours(48)));
        assertEquals(InboxProcessingResult.PROCESSED, deliver(first.json()));
        assertEquals("PENDING", row(first.eventId()).status());

        assertEquals(InboxProcessingResult.PROCESSED,
            deliver(closed(invitation, CompanyInvitationClosedEvent.Reason.REVOKED, now())));

        assertEquals(new Row("CANCELLED", InvitationObsolescenceRepository.CLOSED, true), row(first.eventId()));
        assertEquals("REVOKED", jdbc.queryForObject(
            "SELECT reason FROM invitation_closures WHERE invitation_id = ?", String.class, invitation));
    }

    @Test
    void aDeliveryArrivingAfterTheClosureIsBornCancelledWithoutStoringTheToken() {
        UUID invitation = UUID.randomUUID();
        // Fuera de orden: el cierre (aceptada) se procesa antes que el evento de entrega publicado antes.
        assertEquals(InboxProcessingResult.PROCESSED,
            deliver(closed(invitation, CompanyInvitationClosedEvent.Reason.ACCEPTED, now())));
        var late = created(invitation, now().plus(Duration.ofHours(48)));

        assertEquals(InboxProcessingResult.PROCESSED, deliver(late.json()));

        assertEquals(new Row("CANCELLED", InvitationObsolescenceRepository.CLOSED, false), row(late.eventId()));
        assertTrue(claim(10).isEmpty(),
            "nada queda disponible para enviar");
    }

    @Test
    void aResendSupersedesTheOlderPendingMail() {
        UUID invitation = UUID.randomUUID();
        var original = created(invitation, now().plus(Duration.ofHours(48)));
        var resent = created(invitation, now().plus(Duration.ofHours(49)));

        deliver(original.json());
        deliver(resent.json());

        assertEquals(new Row("CANCELLED", InvitationObsolescenceRepository.SUPERSEDED, true), row(original.eventId()));
        assertEquals("PENDING", row(resent.eventId()).status());
    }

    @Test
    void anOlderDeliveryArrivingAfterTheResendIsBornCancelled() {
        UUID invitation = UUID.randomUUID();
        var original = created(invitation, now().plus(Duration.ofHours(48)));
        var resent = created(invitation, now().plus(Duration.ofHours(49)));

        deliver(resent.json());
        deliver(original.json());

        assertEquals("PENDING", row(resent.eventId()).status());
        assertEquals(new Row("CANCELLED", InvitationObsolescenceRepository.SUPERSEDED, false), row(original.eventId()));
    }

    @Test
    void otherInvitationsAreNotAffected() {
        UUID closedInvitation = UUID.randomUUID();
        var other = created(UUID.randomUUID(), now().plus(Duration.ofHours(48)));
        deliver(created(closedInvitation, now().plus(Duration.ofHours(48))).json());
        deliver(other.json());

        deliver(closed(closedInvitation, CompanyInvitationClosedEvent.Reason.DECLINED, now()));

        assertEquals("PENDING", row(other.eventId()).status());
    }

    @Test
    void aClaimedMailWhoseSmtpHasNotStartedIsCancelledAndTheWorkerCannotStartIt() {
        UUID invitation = UUID.randomUUID();
        var mail = created(invitation, now().plus(Duration.ofHours(48)));
        deliver(mail.json());
        ClaimedNotification claimed = claimOne();

        deliver(closed(invitation, CompanyInvitationClosedEvent.Reason.REVOKED, now()));

        assertEquals("CANCELLED", row(mail.eventId()).status());
        assertFalse(started(claimed),
            "el inicio de SMTP se rechaza: la reclamación ya no es la vigente");
    }

    @Test
    void aMailWhoseSmtpAlreadyStartedIsNotRewritten() {
        UUID invitation = UUID.randomUUID();
        var mail = created(invitation, now().plus(Duration.ofHours(48)));
        deliver(mail.json());
        ClaimedNotification claimed = claimOne();
        assertTrue(started(claimed));

        deliver(closed(invitation, CompanyInvitationClosedEvent.Reason.REVOKED, now()));

        // SMTP no se puede retirar: se conserva el resultado del worker (el enlace ya no es aceptable en Company).
        assertEquals("PROCESSING", row(mail.eventId()).status());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM invitation_closures", Integer.class));
    }

    /** Cancelar y empezar SMTP compiten por la misma fila: exactamente uno de los dos gana. */
    @RepeatedTest(10)
    void closingAndStartingDeliveryConcurrentlyHaveExactlyOneWinner() throws Exception {
        UUID invitation = UUID.randomUUID();
        var mail = created(invitation, now().plus(Duration.ofHours(48)));
        deliver(mail.json());
        ClaimedNotification claimed = claimOne();
        String closedJson = closed(invitation, CompanyInvitationClosedEvent.Reason.REVOKED, now());
        var start = new CountDownLatch(1);

        var close = CompletableFuture.supplyAsync(() -> { await(start); return deliver(closedJson); }, pool);
        var send = CompletableFuture.supplyAsync(() -> {
            await(start);
            return started(claimed);
        }, pool);
        start.countDown();

        assertEquals(InboxProcessingResult.PROCESSED, close.get(30, TimeUnit.SECONDS));
        boolean started = send.get(30, TimeUnit.SECONDS);
        String status = row(mail.eventId()).status();
        if (started) {
            assertEquals("PROCESSING", status, "SMTP empezó antes: no se cancela");
        } else {
            assertEquals("CANCELLED", status, "el cierre ganó: no se envía");
        }
    }

    @Test
    void repeatedClosureIsIdempotentAndAnUnknownReasonIsRejected() {
        UUID invitation = UUID.randomUUID();
        String json = closed(invitation, CompanyInvitationClosedEvent.Reason.REVOKED, now());
        assertEquals(InboxProcessingResult.PROCESSED, deliver(json));
        assertEquals(InboxProcessingResult.DUPLICATE, deliver(json));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM invitation_closures", Integer.class));

        String unknown = InvitationEventFixtures.mutate(closed(UUID.randomUUID(),
            CompanyInvitationClosedEvent.Reason.REVOKED, now()), root -> InvitationEventFixtures.data(root)
            .put("reason", "EXPIRED"));
        var error = assertThrows(InvalidEventException.class, () -> validator.validate(unknown, null));
        assertEquals("INVALID_CLOSE_REASON", error.code());
        assertNull(jdbc.queryForObject("SELECT max(reason) FROM invitation_closures WHERE reason = 'EXPIRED'",
            String.class));
    }

    /** Mismas sentencias que el worker (NotificationClaimService / NotificationDeliveryStateService). */
    private List<ClaimedNotification> claim(int limit) {
        return tx.execute(st -> notifications.claim("test-worker", now(), now().plusSeconds(60), 5, limit));
    }

    private boolean started(ClaimedNotification claimed) {
        return Boolean.TRUE.equals(tx.execute(st ->
            notifications.markDeliveryStarted(claimed.notificationId(), claimed.claimId(), now())));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
