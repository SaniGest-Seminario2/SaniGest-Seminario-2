package com.sanigest.company.entity;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.CompanyType;
import com.sanigest.company.enums.EconomicActivity;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.exceptions.InvitationStateException;
import com.sanigest.company.exceptions.InvitationStateException.Reason;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class CompanyInvitationTest {

    private static final Instant CREATED = Instant.parse("2026-01-10T12:00:00Z");
    private static final Instant EXPIRES = CREATED.plus(Duration.ofHours(48));
    private static final Instant BEFORE_EXPIRY = EXPIRES.minusSeconds(1);
    private static final Instant AFTER_EXPIRY = EXPIRES.plusSeconds(1);
    private static final String HASH = "a".repeat(64);
    private static final UUID INVITER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ACTOR = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final Company company = new Company("Acme", "Acme SRL", "123456789", CompanyType.PERSONA_JURIDICA,
        EconomicActivity.SERVICIOS, "contacto@example.com", "Santo Domingo", "Santo Domingo Este", "DOP",
        "Calle principal 1", UUID.randomUUID());

    private CompanyInvitation invitation() {
        return new CompanyInvitation(company, "persona@example.com", CompanyRole.CASHIER, HASH, INVITER, CREATED, EXPIRES);
    }

    // --- Creación ---

    @Test
    void createsValidPendingInvitationAssociatedWithCompany() {
        var invitation = invitation();

        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
        assertTrue(invitation.isPending());
        assertSame(company, invitation.getCompany());
        assertEquals("persona@example.com", invitation.getEmail());
        assertEquals(CompanyRole.CASHIER, invitation.getRole());
        assertEquals(HASH, invitation.getTokenHash());
        assertEquals(INVITER, invitation.getInvitedBy());
        assertEquals(CREATED, invitation.getCreatedAt());
        assertEquals(CREATED, invitation.getUpdatedAt());
        assertEquals(EXPIRES, invitation.getExpiresAt());
        assertNull(invitation.getAcceptedBy());
        assertNull(invitation.getAcceptedAt());
        assertNull(invitation.getRevokedBy());
        assertNull(invitation.getRevokedAt());
    }

    @Test
    void normalizesEmailWithoutProviderSpecificRewrites() {
        var invitation = new CompanyInvitation(company, "  Juan.Perez+Ventas@Example.COM ", CompanyRole.VIEWER,
            HASH, INVITER, CREATED, EXPIRES);
        assertEquals("juan.perez+ventas@example.com", invitation.getEmail());
    }

    @ParameterizedTest
    @ValueSource(strings = {"no-es-correo", "a@b", "@example.com", "persona@", "dos@@example.com", "con espacio@example.com"})
    void rejectsInvalidEmail(String email) {
        var e = assertThrows(ServiceException.class, () -> new CompanyInvitation(company, email, CompanyRole.VIEWER,
            HASH, INVITER, CREATED, EXPIRES));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsMissingEmail(String email) {
        var e = assertThrows(ServiceException.class, () -> new CompanyInvitation(company, email, CompanyRole.VIEWER,
            HASH, INVITER, CREATED, EXPIRES));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        assertEquals("El correo electrónico es obligatorio", e.getMessage());
    }

    @Test
    void rejectsEmailLongerThan254Characters() {
        String email = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(63) + ".com";
        assertTrue(email.length() > 254);
        var e = assertThrows(ServiceException.class, () -> new CompanyInvitation(company, email, CompanyRole.VIEWER,
            HASH, INVITER, CREATED, EXPIRES));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
    }

    @Test
    void rejectsOwnerRole() {
        var e = assertThrows(ServiceException.class, () -> new CompanyInvitation(company, "persona@example.com",
            CompanyRole.OWNER, HASH, INVITER, CREATED, EXPIRES));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        assertEquals("El rol OWNER no puede asignarse mediante invitaciones", e.getMessage());
    }

    @ParameterizedTest
    @EnumSource(value = CompanyRole.class, names = "OWNER", mode = EnumSource.Mode.EXCLUDE)
    void acceptsEveryOtherRole(CompanyRole role) {
        var invitation = new CompanyInvitation(company, "persona@example.com", role, HASH, INVITER, CREATED, EXPIRES);
        assertEquals(role, invitation.getRole());
    }

    @Test
    void rejectsNullRole() {
        var e = assertThrows(ServiceException.class, () -> new CompanyInvitation(company, "persona@example.com",
            null, HASH, INVITER, CREATED, EXPIRES));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"abc", "token-original-no-hash",
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", // mayúsculas
        "gggggggggggggggggggggggggggggggggggggggggggggggggggggggggggggggg", // no hexadecimal
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}) // 65
    void rejectsInvalidTokenHashWithoutEchoingIt(String hash) {
        var e = assertThrows(IllegalArgumentException.class, () -> new CompanyInvitation(company,
            "persona@example.com", CompanyRole.VIEWER, hash, INVITER, CREATED, EXPIRES));
        if (hash != null && !hash.isEmpty()) {
            assertFalse(e.getMessage().contains(hash));
        }
    }

    @Test
    void rejectsNullInviterCompanyAndDates() {
        assertThrows(NullPointerException.class, () -> new CompanyInvitation(company, "persona@example.com",
            CompanyRole.VIEWER, HASH, null, CREATED, EXPIRES));
        assertThrows(NullPointerException.class, () -> new CompanyInvitation(null, "persona@example.com",
            CompanyRole.VIEWER, HASH, INVITER, CREATED, EXPIRES));
        assertThrows(NullPointerException.class, () -> new CompanyInvitation(company, "persona@example.com",
            CompanyRole.VIEWER, HASH, INVITER, null, EXPIRES));
        assertThrows(NullPointerException.class, () -> new CompanyInvitation(company, "persona@example.com",
            CompanyRole.VIEWER, HASH, INVITER, CREATED, null));
    }

    @Test
    void rejectsExpirationNotAfterCreation() {
        assertThrows(IllegalArgumentException.class, () -> new CompanyInvitation(company, "persona@example.com",
            CompanyRole.VIEWER, HASH, INVITER, CREATED, CREATED));
        assertThrows(IllegalArgumentException.class, () -> new CompanyInvitation(company, "persona@example.com",
            CompanyRole.VIEWER, HASH, INVITER, CREATED, CREATED.minusSeconds(1)));
    }

    @Test
    void truncatesInstantsToPostgresMicrosecondPrecision() {
        var invitation = new CompanyInvitation(company, "persona@example.com", CompanyRole.VIEWER, HASH, INVITER,
            CREATED.plusNanos(123_456_789), EXPIRES.plusNanos(999));
        assertEquals(CREATED.plusNanos(123_456_000), invitation.getCreatedAt());
        assertEquals(EXPIRES, invitation.getExpiresAt());
    }

    @Test
    void toStringDoesNotExposeHashOrEmail() {
        var text = invitation().toString();
        assertFalse(text.contains(HASH));
        assertFalse(text.contains("persona@example.com"));
    }

    // --- Vigencia ---

    @Test
    void isCurrentBeforeExpiration() {
        var invitation = invitation();
        assertFalse(invitation.isExpired(BEFORE_EXPIRY));
        assertTrue(invitation.isAcceptable(BEFORE_EXPIRY));
    }

    @Test
    void isExpiredAfterExpiration() {
        var invitation = invitation();
        assertTrue(invitation.isExpired(AFTER_EXPIRY));
        assertFalse(invitation.isAcceptable(AFTER_EXPIRY));
        assertTrue(invitation.isPending(), "La expiración efectiva no depende de un proceso que cambie el estado");
    }

    @Test
    void isExpiredExactlyAtExpiration() {
        var invitation = invitation();
        assertTrue(invitation.isExpired(EXPIRES));
        assertFalse(invitation.isAcceptable(EXPIRES));
    }

    // --- Aceptación ---

    @Test
    void acceptsPendingCurrentInvitation() {
        var invitation = invitation();
        invitation.markAccepted(ACTOR, BEFORE_EXPIRY);

        assertEquals(InvitationStatus.ACCEPTED, invitation.getStatus());
        assertEquals(ACTOR, invitation.getAcceptedBy());
        assertEquals(BEFORE_EXPIRY, invitation.getAcceptedAt());
        assertEquals(BEFORE_EXPIRY, invitation.getUpdatedAt());
        assertFalse(invitation.isPending());
        assertFalse(invitation.isAcceptable(BEFORE_EXPIRY));
        assertNull(invitation.getRevokedBy());
    }

    @Test
    void rejectsDoubleAcceptance() {
        var invitation = invitation();
        invitation.markAccepted(ACTOR, BEFORE_EXPIRY);

        assertReason(Reason.ALREADY_ACCEPTED, () -> invitation.markAccepted(UUID.randomUUID(), BEFORE_EXPIRY));
        assertEquals(ACTOR, invitation.getAcceptedBy());
    }

    @Test
    void rejectsAcceptingExpiredPendingInvitationWithoutChangingIt() {
        var invitation = invitation();

        assertReason(Reason.EXPIRED, () -> invitation.markAccepted(ACTOR, EXPIRES));
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
        assertNull(invitation.getAcceptedBy());
    }

    @Test
    void rejectsAcceptingRevokedInvitation() {
        var invitation = invitation();
        invitation.markRevoked(ACTOR, BEFORE_EXPIRY);

        assertReason(Reason.REVOKED, () -> invitation.markAccepted(UUID.randomUUID(), BEFORE_EXPIRY));
    }

    @Test
    void rejectsAcceptingWithoutUser() {
        assertThrows(NullPointerException.class, () -> invitation().markAccepted(null, BEFORE_EXPIRY));
    }

    // --- Revocación ---

    @Test
    void revokesPendingCurrentInvitation() {
        var invitation = invitation();
        invitation.markRevoked(ACTOR, BEFORE_EXPIRY);

        assertEquals(InvitationStatus.REVOKED, invitation.getStatus());
        assertEquals(ACTOR, invitation.getRevokedBy());
        assertEquals(BEFORE_EXPIRY, invitation.getRevokedAt());
        assertEquals(BEFORE_EXPIRY, invitation.getUpdatedAt());
        assertNull(invitation.getAcceptedBy());
    }

    @Test
    void rejectsRevokingExpiredPendingInvitation() {
        var invitation = invitation();
        assertReason(Reason.EXPIRED, () -> invitation.markRevoked(ACTOR, AFTER_EXPIRY));
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
    }

    // --- Expiración ---

    @Test
    void expiresPendingInvitationAtOrAfterExpiration() {
        var atLimit = invitation();
        atLimit.markExpired(EXPIRES);
        assertEquals(InvitationStatus.EXPIRED, atLimit.getStatus());
        assertEquals(EXPIRES, atLimit.getUpdatedAt());

        var after = invitation();
        after.markExpired(AFTER_EXPIRY);
        assertEquals(InvitationStatus.EXPIRED, after.getStatus());
    }

    @Test
    void rejectsPrematureExpiration() {
        var invitation = invitation();
        assertReason(Reason.NOT_EXPIRED, () -> invitation.markExpired(BEFORE_EXPIRY));
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
    }

    // --- Estados terminales ---

    @Test
    void acceptedIsTerminal() {
        var invitation = invitation();
        invitation.markAccepted(ACTOR, BEFORE_EXPIRY);

        assertReason(Reason.ALREADY_ACCEPTED, () -> invitation.markRevoked(ACTOR, BEFORE_EXPIRY));
        assertReason(Reason.ALREADY_ACCEPTED, () -> invitation.markExpired(AFTER_EXPIRY));
        assertEquals(InvitationStatus.ACCEPTED, invitation.getStatus());
    }

    @Test
    void revokedIsTerminal() {
        var invitation = invitation();
        invitation.markRevoked(ACTOR, BEFORE_EXPIRY);

        assertReason(Reason.REVOKED, () -> invitation.markRevoked(ACTOR, BEFORE_EXPIRY));
        assertReason(Reason.REVOKED, () -> invitation.markExpired(AFTER_EXPIRY));
        assertEquals(InvitationStatus.REVOKED, invitation.getStatus());
    }

    @Test
    void expiredIsTerminal() {
        var invitation = invitation();
        invitation.markExpired(AFTER_EXPIRY);

        assertReason(Reason.EXPIRED, () -> invitation.markAccepted(ACTOR, AFTER_EXPIRY));
        assertReason(Reason.EXPIRED, () -> invitation.markRevoked(ACTOR, AFTER_EXPIRY));
        assertReason(Reason.EXPIRED, () -> invitation.markExpired(AFTER_EXPIRY));
        // Aunque el reloj retroceda, EXPIRED no vuelve a ser aceptable.
        assertReason(Reason.EXPIRED, () -> invitation.markAccepted(ACTOR, BEFORE_EXPIRY));
        assertFalse(invitation.isAcceptable(BEFORE_EXPIRY));
        assertEquals(InvitationStatus.EXPIRED, invitation.getStatus());
    }

    @Test
    void onlyPendingIsNonTerminal() {
        assertFalse(InvitationStatus.PENDING.isTerminal());
        assertTrue(InvitationStatus.ACCEPTED.isTerminal());
        assertTrue(InvitationStatus.EXPIRED.isTerminal());
        assertTrue(InvitationStatus.REVOKED.isTerminal());
    }

    @Test
    void stateErrorsAreClassifiedAndSafe() {
        var invitation = invitation();
        invitation.markAccepted(ACTOR, BEFORE_EXPIRY);
        var e = assertThrows(InvitationStateException.class, () -> invitation.markAccepted(ACTOR, BEFORE_EXPIRY));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        assertEquals("La invitación ya fue aceptada", e.getMessage());
        assertFalse(e.getMessage().contains(HASH));
    }

    private static void assertReason(Reason expected, org.junit.jupiter.api.function.Executable action) {
        var e = assertThrows(InvitationStateException.class, action);
        assertEquals(expected, e.getReason());
    }
}
