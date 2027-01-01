package com.sanigest.notification.entity;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.enums.status.NotificationStatus;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Domain model of {@link Notification}, without Spring or external services. Fixed dates. */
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
        var draft = draft("ana@example.com");
        Object[] fields = {draft.sourceEventId(), draft.sourceService(), draft.correlationId(), draft.companyId(),
            draft.referenceId(),
            draft.type(), draft.channel(), draft.recipient(), draft.templateKey(), draft.templateVersion(),
            draft.expiresAt()};
        fields = change.apply(fields);
        return new Notification.Draft((UUID) fields[0], (String) fields[1], (String) fields[2], (Long) fields[3],
            (String) fields[4],
            (NotificationType) fields[5], (NotificationChannel) fields[6], (String) fields[7], (String) fields[8],
            (Integer) fields[9],
            (Instant) fields[10]);
    }

    static Notification.Draft set(int index, Object value) {
        return with(fields -> { fields[index] = value; return fields; });
    }

    // 1-6
    @Test
    void createsValidPendingNotification() {
        var notification = Notification.create(draft("ana@example.com"), NOW);

        assertNotNull(notification.getId());
        assertNotEquals(EVENT_ID, notification.getId(), "the delivery id is not the eventId");
        assertEquals(EVENT_ID, notification.getSourceEventId());
        assertEquals("company-service", notification.getSourceService());
        assertEquals("corr-123", notification.getCorrelationId());
        assertEquals(42L, notification.getCompanyId());
        assertEquals(INVITATION_ID, notification.getReferenceId());
        assertEquals(NotificationType.COMPANY_INVITATION, notification.getType());
        assertEquals(NotificationChannel.EMAIL, notification.getChannel());
        assertEquals("company-invitation", notification.getTemplateKey());
        assertEquals(1, notification.getTemplateVersion());
        assertEquals(EXPIRES, notification.getExpiresAt());

        assertEquals(NotificationStatus.PENDING, notification.getStatus());
        assertTrue(notification.isPending());
        assertFalse(notification.isTerminal());
        assertEquals(0, notification.getAttempts());
        assertEquals(NOW, notification.getCreatedAt());
        assertEquals(NOW, notification.getUpdatedAt());
        assertEquals(NOW, notification.getNextAttemptAt());
        assertNull(notification.getSentAt());
        assertNull(notification.getLastErrorCode());
        assertNull(notification.getLockedBy());
        assertNull(notification.getLockedUntil());
        assertNull(notification.getClaimId());
        assertNull(notification.getVersion(), "JPA assigns the version on persisting");
    }

    @Test
    void eachNotificationGetsItsOwnId() {
        assertNotEquals(Notification.create(draft("ana@example.com"), NOW).getId(),
            Notification.create(draft("ana@example.com"), NOW).getId());
    }

    @Test
    void truncatesTimestampsToMicroseconds() {
        var notification = Notification.create(draft("ana@example.com"), NOW.plusNanos(999));
        assertEquals(NOW, notification.getCreatedAt());
    }

    // 7
    @Test
    void normalizesEmailRecipient() {
        assertEquals("ana.perez@example.com", Notification.create(draft("  Ana.Perez@Example.COM "), NOW).getRecipient());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "ana", "ana@", "@example.com", "ana@example", "ana perez@example.com", "a@b@c.com"})
    void rejectsInvalidEmailRecipientWithoutEchoingIt(String recipient) {
        var exception = assertThrows(IllegalArgumentException.class, () -> Notification.create(draft(recipient), NOW));
        assertTrue(exception.getMessage().startsWith("recipient"));
        if (!recipient.isBlank()) {
            assertFalse(exception.getMessage().contains(recipient.strip()), "the message must not include the value");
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
        var notification = Notification.create(draft("ana@example.com"), NOW);
        assertFalse(notification.isExpired(NOW));
        assertFalse(notification.isExpired(EXPIRES.minusNanos(1000)));
        assertTrue(notification.isExpired(EXPIRES));
        assertTrue(notification.isExpired(EXPIRES.plusSeconds(1)));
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
        var notification = Notification.create(draft("ana@example.com"), NOW);
        notification.cancel(NOW.plusSeconds(5));
        assertEquals(NotificationStatus.CANCELLED, notification.getStatus());
        assertTrue(notification.isTerminal());
        assertEquals(NOW.plusSeconds(5), notification.getUpdatedAt());
        assertThrows(IllegalStateException.class, () -> notification.cancel(NOW.plusSeconds(6)));
        assertThrows(IllegalStateException.class, () -> notification.expire(EXPIRES));
    }

    @Test
    void expireOnlyWhenPendingAndExpired() {
        var notification = Notification.create(draft("ana@example.com"), NOW);
        assertThrows(IllegalStateException.class, () -> notification.expire(EXPIRES.minusSeconds(1)));
        assertEquals(NotificationStatus.PENDING, notification.getStatus());
        notification.expire(EXPIRES);
        assertEquals(NotificationStatus.EXPIRED, notification.getStatus());
        assertThrows(IllegalStateException.class, () -> notification.cancel(EXPIRES));
    }

    @Test
    void transitionRejectsTimeBeforeCreation() {
        var notification = Notification.create(draft("ana@example.com"), NOW);
        assertThrows(IllegalArgumentException.class, () -> notification.cancel(NOW.minusSeconds(1)));
        assertEquals(NotificationStatus.PENDING, notification.getStatus());
    }

    // 14
    @Test
    void toStringHasNoPersonalOrSensitiveData() {
        var notification = Notification.create(draft("ana.perez@example.com"), NOW);
        assertFalse(notification.toString().contains("ana.perez"));
        assertFalse(notification.toString().contains("corr-123"));
        assertFalse(draft("ana.perez@example.com").toString().contains("ana.perez"));
        assertTrue(notification.toString().contains(notification.getId().toString()));
    }

    @Test
    void createExpiredKeepsTraceabilityButIsTerminalAndNotPending() {
        var draft = draft("Ana@Example.com");
        var expired = new Notification.Draft(draft.sourceEventId(), draft.sourceService(), draft.correlationId(),
            draft.companyId(),
            draft.referenceId(), draft.type(), draft.channel(), draft.recipient(), draft.templateKey(),
            draft.templateVersion(),
            NOW.minusSeconds(5));
        var notification = Notification.createExpired(expired, NOW);
        assertEquals(NotificationStatus.EXPIRED, notification.getStatus());
        assertEquals(NOW.minusSeconds(5), notification.getExpiresAt());
        assertEquals("ana@example.com", notification.getRecipient(), "same normalization rules as create");
        assertFalse(notification.isPending());
        assertTrue(notification.isTerminal());
        assertTrue(notification.isExpired(NOW));
    }

    @Test
    void createExpiredRequiresAPastOrPresentExpiration() {
        var draft = draft("ana@example.com");
        assertThrows(IllegalArgumentException.class, () -> Notification.createExpired(draft, NOW), "future expiresAt");
        var noExpiry = new Notification.Draft(draft.sourceEventId(), draft.sourceService(), draft.correlationId(),
            draft.companyId(),
            draft.referenceId(), draft.type(), draft.channel(), draft.recipient(), draft.templateKey(),
            draft.templateVersion(), null);
        assertThrows(IllegalArgumentException.class, () -> Notification.createExpired(noExpiry, NOW));
        var exactly = new Notification.Draft(draft.sourceEventId(), draft.sourceService(), draft.correlationId(),
            draft.companyId(),
            draft.referenceId(), draft.type(), draft.channel(), draft.recipient(), draft.templateKey(),
            draft.templateVersion(), NOW);
        assertEquals(NotificationStatus.EXPIRED, Notification.createExpired(exactly, NOW).getStatus());
        var invalidRecipient = new Notification.Draft(draft.sourceEventId(), draft.sourceService(),
            draft.correlationId(),
            draft.companyId(), draft.referenceId(), draft.type(), draft.channel(), "no-es-correo", draft.templateKey(),
            draft.templateVersion(), NOW);
        assertThrows(IllegalArgumentException.class, () -> Notification.createExpired(invalidRecipient, NOW));
    }

    private static void assertMessage(String field, Notification.Draft draft) {
        var exception = assertThrows(IllegalArgumentException.class, () -> Notification.create(draft, NOW));
        assertTrue(exception.getMessage().startsWith(field), () -> "unexpected message: " + exception.getMessage());
    }
}
