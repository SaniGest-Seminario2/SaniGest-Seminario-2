package com.sanigest.notification.entity;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.enums.NotificationStatus;
import com.sanigest.notification.enums.NotificationType;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Modelo de dominio de {@link Notification}, sin Spring ni servicios externos. Fechas fijas. */
class NotificationTest {

    static final Instant NOW = Instant.parse("2026-01-10T10:00:00.123456Z");
    static final Instant EXPIRES = NOW.plus(Duration.ofHours(48));
    static final UUID EVENT_ID = UUID.fromString("7f1c2a4e-0b7d-4a51-9a0e-3a5c1f0d9b21");
    static final String INVITATION_ID = "0d6a6a2c-4d4f-4c6e-8d41-7c1b3c1e2f10";

    static Notification.Draft draft(String recipient) {
        return new Notification.Draft(EVENT_ID, "company-service", "corr-123", 42L, INVITATION_ID,
            NotificationType.COMPANY_INVITATION, NotificationChannel.EMAIL, recipient, "company-invitation", 1, EXPIRES);
    }

    static Notification.Draft with(java.util.function.UnaryOperator<Object[]> change) {
        var d = draft("ana@example.com");
        Object[] f = {d.sourceEventId(), d.sourceService(), d.correlationId(), d.companyId(), d.referenceId(),
            d.type(), d.channel(), d.recipient(), d.templateKey(), d.templateVersion(), d.expiresAt()};
        f = change.apply(f);
        return new Notification.Draft((UUID) f[0], (String) f[1], (String) f[2], (Long) f[3], (String) f[4],
            (NotificationType) f[5], (NotificationChannel) f[6], (String) f[7], (String) f[8], (Integer) f[9],
            (Instant) f[10]);
    }

    static Notification.Draft set(int index, Object value) {
        return with(f -> { f[index] = value; return f; });
    }

    // 1-6
    @Test
    void createsValidPendingNotification() {
        var n = Notification.create(draft("ana@example.com"), NOW);

        assertNotNull(n.getId());
        assertNotEquals(EVENT_ID, n.getId(), "el id de la entrega no es el eventId");
        assertEquals(EVENT_ID, n.getSourceEventId());
        assertEquals("company-service", n.getSourceService());
        assertEquals("corr-123", n.getCorrelationId());
        assertEquals(42L, n.getCompanyId());
        assertEquals(INVITATION_ID, n.getReferenceId());
        assertEquals(NotificationType.COMPANY_INVITATION, n.getType());
        assertEquals(NotificationChannel.EMAIL, n.getChannel());
        assertEquals("company-invitation", n.getTemplateKey());
        assertEquals(1, n.getTemplateVersion());
        assertEquals(EXPIRES, n.getExpiresAt());

        assertEquals(NotificationStatus.PENDING, n.getStatus());
        assertTrue(n.isPending());
        assertFalse(n.isTerminal());
        assertEquals(0, n.getAttempts());
        assertEquals(NOW, n.getCreatedAt());
        assertEquals(NOW, n.getUpdatedAt());
        assertEquals(NOW, n.getNextAttemptAt());
        assertNull(n.getSentAt());
        assertNull(n.getLastErrorCode());
        assertNull(n.getLockedBy());
        assertNull(n.getLockedUntil());
        assertNull(n.getClaimId());
        assertNull(n.getVersion(), "la versión la asigna JPA al persistir");
    }

    @Test
    void eachNotificationGetsItsOwnId() {
        assertNotEquals(Notification.create(draft("ana@example.com"), NOW).getId(),
            Notification.create(draft("ana@example.com"), NOW).getId());
    }

    @Test
    void truncatesTimestampsToMicroseconds() {
        var n = Notification.create(draft("ana@example.com"), NOW.plusNanos(999));
        assertEquals(NOW, n.getCreatedAt());
    }

    // 7
    @Test
    void normalizesEmailRecipient() {
        assertEquals("ana.perez@example.com", Notification.create(draft("  Ana.Perez@Example.COM "), NOW).getRecipient());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "ana", "ana@", "@example.com", "ana@example", "ana perez@example.com", "a@b@c.com"})
    void rejectsInvalidEmailRecipientWithoutEchoingIt(String recipient) {
        var e = assertThrows(IllegalArgumentException.class, () -> Notification.create(draft(recipient), NOW));
        assertTrue(e.getMessage().startsWith("recipient"));
        if (!recipient.isBlank()) {
            assertFalse(e.getMessage().contains(recipient.strip()), "el mensaje no debe incluir el valor");
        }
    }

    @Test
    void rejectsNullAndTooLongRecipient() {
        assertThrows(IllegalArgumentException.class, () -> Notification.create(draft(null), NOW));
        String longEmail = "a".repeat(250) + "@example.com";
        assertThrows(IllegalArgumentException.class, () -> Notification.create(draft(longEmail), NOW));
    }

    // 8
    @Test
    void rejectsMissingRequiredFields() {
        assertMessage("sourceEventId", set(0, null));
        assertMessage("sourceService", set(1, null));
        assertMessage("sourceService", set(1, "  "));
        assertMessage("sourceService", set(1, "Company Service"));
        assertMessage("type", set(5, null));
        assertMessage("channel", set(6, null));
        assertMessage("templateKey", set(8, null));
        assertMessage("templateKey", set(8, "Company Invitation"));
        assertThrows(NullPointerException.class, () -> Notification.create(null, NOW));
        assertThrows(NullPointerException.class, () -> Notification.create(draft("ana@example.com"), null));
    }

    @Test
    void enforcesReferencesRequiredByTheType() {
        assertMessage("companyId", set(3, null));
        assertMessage("companyId", set(3, 0L));
        assertMessage("referenceId", set(4, null));
        assertMessage("referenceId", set(4, "id con espacios"));
        assertMessage("referenceId", set(4, "x".repeat(Notification.REFERENCE_ID_MAX + 1)));
        assertMessage("correlationId", set(2, "corr\nid"));
    }

    @Test
    void correlationIdIsOptional() {
        assertNull(Notification.create(set(2, null), NOW).getCorrelationId());
    }

    // 9
    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsInvalidTemplateVersion(int version) {
        assertMessage("templateVersion", set(9, version));
    }

    // 10
    @Test
    void rejectsInvalidExpiration() {
        assertMessage("expiresAt", set(10, null));
        assertMessage("expiresAt", set(10, NOW));
        assertMessage("expiresAt", set(10, NOW.minusSeconds(1)));
    }

    // 11-12
    @Test
    void detectsExpirationExactlyAtExpiresAt() {
        var n = Notification.create(draft("ana@example.com"), NOW);
        assertFalse(n.isExpired(NOW));
        assertFalse(n.isExpired(EXPIRES.minusNanos(1000)));
        assertTrue(n.isExpired(EXPIRES));
        assertTrue(n.isExpired(EXPIRES.plusSeconds(1)));
    }

    // 13
    @Test
    void terminalStatesAreSentFailedCancelledExpiredAndDeliveryUnknown() {
        var terminal = EnumSet.of(NotificationStatus.SENT, NotificationStatus.FAILED, NotificationStatus.DELIVERY_UNKNOWN,
            NotificationStatus.CANCELLED, NotificationStatus.EXPIRED);
        for (var status : NotificationStatus.values()) {
            assertEquals(terminal.contains(status), status.isTerminal(), status.name());
        }
    }

    @Test
    void cancelOnlyFromPending() {
        var n = Notification.create(draft("ana@example.com"), NOW);
        n.cancel(NOW.plusSeconds(5));
        assertEquals(NotificationStatus.CANCELLED, n.getStatus());
        assertTrue(n.isTerminal());
        assertEquals(NOW.plusSeconds(5), n.getUpdatedAt());
        assertThrows(IllegalStateException.class, () -> n.cancel(NOW.plusSeconds(6)));
        assertThrows(IllegalStateException.class, () -> n.expire(EXPIRES));
    }

    @Test
    void expireOnlyWhenPendingAndExpired() {
        var n = Notification.create(draft("ana@example.com"), NOW);
        assertThrows(IllegalStateException.class, () -> n.expire(EXPIRES.minusSeconds(1)));
        assertEquals(NotificationStatus.PENDING, n.getStatus());
        n.expire(EXPIRES);
        assertEquals(NotificationStatus.EXPIRED, n.getStatus());
        assertThrows(IllegalStateException.class, () -> n.cancel(EXPIRES));
    }

    @Test
    void transitionRejectsTimeBeforeCreation() {
        var n = Notification.create(draft("ana@example.com"), NOW);
        assertThrows(IllegalArgumentException.class, () -> n.cancel(NOW.minusSeconds(1)));
        assertEquals(NotificationStatus.PENDING, n.getStatus());
    }

    // 14
    @Test
    void toStringHasNoPersonalOrSensitiveData() {
        var n = Notification.create(draft("ana.perez@example.com"), NOW);
        assertFalse(n.toString().contains("ana.perez"));
        assertFalse(n.toString().contains("corr-123"));
        assertFalse(draft("ana.perez@example.com").toString().contains("ana.perez"));
        assertTrue(n.toString().contains(n.getId().toString()));
    }

    @Test
    void createExpiredKeepsTraceabilityButIsTerminalAndNotPending() {
        var d = draft("Ana@Example.com");
        var expired = new Notification.Draft(d.sourceEventId(), d.sourceService(), d.correlationId(), d.companyId(),
            d.referenceId(), d.type(), d.channel(), d.recipient(), d.templateKey(), d.templateVersion(),
            NOW.minusSeconds(5));
        var n = Notification.createExpired(expired, NOW);
        assertEquals(NotificationStatus.EXPIRED, n.getStatus());
        assertEquals(NOW.minusSeconds(5), n.getExpiresAt());
        assertEquals("ana@example.com", n.getRecipient(), "mismas reglas de normalización que create");
        assertFalse(n.isPending());
        assertTrue(n.isTerminal());
        assertTrue(n.isExpired(NOW));
    }

    @Test
    void createExpiredRequiresAPastOrPresentExpiration() {
        var d = draft("ana@example.com");
        assertThrows(IllegalArgumentException.class, () -> Notification.createExpired(d, NOW), "expiresAt futuro");
        var noExpiry = new Notification.Draft(d.sourceEventId(), d.sourceService(), d.correlationId(), d.companyId(),
            d.referenceId(), d.type(), d.channel(), d.recipient(), d.templateKey(), d.templateVersion(), null);
        assertThrows(IllegalArgumentException.class, () -> Notification.createExpired(noExpiry, NOW));
        var exactly = new Notification.Draft(d.sourceEventId(), d.sourceService(), d.correlationId(), d.companyId(),
            d.referenceId(), d.type(), d.channel(), d.recipient(), d.templateKey(), d.templateVersion(), NOW);
        assertEquals(NotificationStatus.EXPIRED, Notification.createExpired(exactly, NOW).getStatus());
        var invalidRecipient = new Notification.Draft(d.sourceEventId(), d.sourceService(), d.correlationId(),
            d.companyId(), d.referenceId(), d.type(), d.channel(), "no-es-correo", d.templateKey(), d.templateVersion(), NOW);
        assertThrows(IllegalArgumentException.class, () -> Notification.createExpired(invalidRecipient, NOW));
    }

    private static void assertMessage(String field, Notification.Draft d) {
        var e = assertThrows(IllegalArgumentException.class, () -> Notification.create(d, NOW));
        assertTrue(e.getMessage().startsWith(field), () -> "mensaje inesperado: " + e.getMessage());
    }
}
