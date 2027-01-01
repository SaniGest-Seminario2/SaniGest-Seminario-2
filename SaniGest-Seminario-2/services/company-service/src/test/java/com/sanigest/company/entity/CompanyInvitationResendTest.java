package com.sanigest.company.entity;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.exceptions.InvitationStateException;
import com.sanigest.company.exceptions.InvitationStateException.Reason;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** Token rotation when resending and effective query status. */
class CompanyInvitationResendTest {

    private static final Instant CREATED = Instant.parse("2026-01-10T12:00:00Z");
    private static final Instant EXPIRES = CREATED.plus(Duration.ofHours(48));
    private static final String HASH = "a".repeat(64);
    private static final String NEW_HASH = "b".repeat(64);
    private static final UUID INVITER = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Test
    void newInvitationCountsItsCreationAsTheFirstSend() {
        var invitation = pending();
        assertEquals(0, invitation.getResendCount());
        assertEquals(CREATED, invitation.getLastSentAt());
    }

    @Test
    void rotationReplacesTheHashRenewsTheExpirationAndCounts() {
        var invitation = pending();
        Instant now = CREATED.plus(Duration.ofHours(1));
        Instant renewed = now.plus(Duration.ofHours(48));

        invitation.rotateToken(NEW_HASH, now, renewed);

        assertEquals(NEW_HASH, invitation.getTokenHash(), "The previous link stops working");
        assertEquals(renewed, invitation.getExpiresAt());
        assertEquals(1, invitation.getResendCount());
        assertEquals(now, invitation.getLastSentAt());
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
    }

    @Test
    void rotationRequiresADifferentValidHashAndAFutureExpiration() {
        var invitation = pending();
        Instant now = CREATED.plusSeconds(60);

        assertThrows(IllegalArgumentException.class, () -> invitation.rotateToken(HASH, now, EXPIRES));
        assertThrows(IllegalArgumentException.class, () -> invitation.rotateToken("B".repeat(64), now, EXPIRES));
        assertThrows(IllegalArgumentException.class, () -> invitation.rotateToken(NEW_HASH, now, now));
        assertEquals(HASH, invitation.getTokenHash());
        assertEquals(0, invitation.getResendCount());
    }

    @Test
    void expiredRevokedOrAcceptedInvitationsAreNotRotated() {
        var expired = pending();
        var exception = assertThrows(InvitationStateException.class,
            () -> expired.rotateToken(NEW_HASH, EXPIRES.plusSeconds(1), EXPIRES.plus(Duration.ofDays(2))));
        assertEquals(Reason.EXPIRED, exception.getReason());

        var revoked = pending();
        revoked.markRevoked(INVITER, CREATED.plusSeconds(10));
        assertThrows(InvitationStateException.class,
            () -> revoked.rotateToken(NEW_HASH, CREATED.plusSeconds(20), EXPIRES));

        var accepted = pending();
        accepted.markAccepted(UUID.randomUUID(), CREATED.plusSeconds(10));
        assertThrows(InvitationStateException.class,
            () -> accepted.rotateToken(NEW_HASH, CREATED.plusSeconds(20), EXPIRES));
        assertEquals(HASH, accepted.getTokenHash());
    }

    @Test
    void overduePendingIsReportedAsExpiredWithoutChangingThePersistedState() {
        var invitation = pending();
        assertEquals(InvitationStatus.PENDING, invitation.effectiveStatus(EXPIRES.minusSeconds(1)));
        assertEquals(InvitationStatus.EXPIRED, invitation.effectiveStatus(EXPIRES));
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());

        var revoked = pending();
        revoked.markRevoked(INVITER, CREATED.plusSeconds(10));
        assertEquals(InvitationStatus.REVOKED, revoked.effectiveStatus(EXPIRES.plusSeconds(1)));
    }

    private static CompanyInvitation pending() {
        return new CompanyInvitation(mock(Company.class), "persona@example.com", CompanyRole.CASHIER, HASH, INVITER,
            CREATED, EXPIRES);
    }
}
