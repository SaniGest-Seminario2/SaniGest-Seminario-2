package com.sanigest.company.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.sanigest.company.dtos.command.AcceptCompanyInvitationCommand;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.exceptions.InvitationErrors;
import com.sanigest.company.messaging.outbox.InvitationDeliveryOutbox;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

/** Branches of AcceptInvitationService without a database. The transactional guarantees are tested with PostgreSQL. */
class AcceptInvitationServiceTest {

    private static final String TOKEN = "Ab-_0123456789abcdefghijklmnopqrstuvwxyzABC";
    private static final UUID USER = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID INVITATION = UUID.fromString("7b52d0d8-13dc-40a3-a227-784ce970de01");
    private static final Instant NOW = Instant.parse("2026-12-14T16:00:00Z");
    private static final CurrentUserIdentity IDENTITY = new CurrentUserIdentity(USER, "Accountant@Example.com", true);

    private final CompanyInvitationRepository invitations = mock(CompanyInvitationRepository.class);
    private final CompanyMembershipRepository memberships = mock(CompanyMembershipRepository.class);
    private final InvitationTokenGenerator tokens = new InvitationTokenGenerator();
    private final AuditService audit = mock(AuditService.class);
    private final InvitationDeliveryOutbox deliveryOutbox = mock(InvitationDeliveryOutbox.class);
    private final AcceptInvitationService service = new AcceptInvitationService(invitations, memberships,
        mock(SubscriptionAccessService.class), tokens, audit,
        deliveryOutbox, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void requiresAnAuthenticatedVerifiedActor() {
        assertCode(ErrorCode.UNAUTHENTICATED, () -> service.acceptInvitation(command(TOKEN), null));
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> service.acceptInvitation(command(TOKEN), new CurrentUserIdentity(USER, "a@example.com", false)));
        verifyNoInteractions(invitations, memberships);
    }

    @Test
    void malformedTokenIsRejectedBeforeReadingTheInvitation() {
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> service.acceptInvitation(command(" " + TOKEN.substring(1)), IDENTITY));
        verifyNoInteractions(invitations, memberships);
    }

    @Test
    void comparesTheVerifiedEmailCaseInsensitivelyAndCreatesTheMembership() {
        var invitation = pending("accountant@example.com");
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));
        when(memberships.findByCompanyIdAndUserIdForUpdate(10L, USER)).thenReturn(Optional.empty());
        when(memberships.saveAndFlush(any())).thenAnswer(invocation -> {
            CompanyMembership membership = invocation.getArgument(0);
            ReflectionTestUtils.setField(membership, "id", UUID.randomUUID()); // JPA would assign it
            return invocation.getArgument(0);
        });

        var result = service.acceptInvitation(command(TOKEN), IDENTITY);

        assertEquals(InvitationStatus.ACCEPTED, invitation.getStatus());
        assertEquals(USER, invitation.getAcceptedBy());
        assertEquals(NOW, invitation.getAcceptedAt());
        assertEquals(CompanyRole.ACCOUNTANT, result.role(), "The role comes from the invitation");
        assertFalse(result.replayed());
        verify(invitations).saveAndFlush(invitation);
        // This invitation's pending emails become obsolete (same transaction, through the outbox).
        verify(deliveryOutbox).appendClosed(invitation,
            com.sanigest.contract.company.event.CompanyInvitationClosedEvent.Reason.ACCEPTED, NOW);
    }

    @Test
    void withoutATokenTheVerifiedRecipientAccepts() {
        var invitation = pending("accountant@example.com");
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));
        when(memberships.findByCompanyIdAndUserIdForUpdate(10L, USER)).thenReturn(Optional.empty());
        when(memberships.saveAndFlush(any())).thenAnswer(invocation -> {
            CompanyMembership membership = invocation.getArgument(0);
            ReflectionTestUtils.setField(membership, "id", UUID.randomUUID()); // JPA would assign it
            return membership;
        });

        var result = service.acceptInvitation(command(null), IDENTITY);

        assertEquals(InvitationStatus.ACCEPTED, invitation.getStatus());
        assertEquals(CompanyRole.ACCOUNTANT, result.role());
    }

    @Test
    void withoutATokenAnotherRecipientGetsTheGenericError() {
        var invitation = pending("otra@example.com");
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));

        var exception = assertCode(ErrorCode.PERMISSION_DENIED,
            () -> service.acceptInvitation(command(null), IDENTITY));

        assertEquals(InvitationErrors.INVALID_INVITATION, exception.getMessage());
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
        verify(memberships, never()).saveAndFlush(any());
    }

    @Test
    void removedMemberRejoinsTheSameRowWithTheInvitedRoleAndBothActionsAreAudited() {
        var invitation = pending("accountant@example.com");
        var removed = new CompanyMembership(invitation.getCompany(), USER, CompanyRole.VIEWER);
        ReflectionTestUtils.setField(removed, "id", UUID.randomUUID());
        removed.remove();
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));
        when(memberships.findByCompanyIdAndUserIdForUpdate(10L, USER)).thenReturn(Optional.of(removed));
        when(memberships.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var result = service.acceptInvitation(command(TOKEN), IDENTITY);

        assertEquals(removed.getId(), result.membershipId(), "It reuses the row: keeps the company-user uniqueness");
        assertEquals(CompanyRole.ACCOUNTANT, removed.getRole());
        assertEquals(com.sanigest.company.enums.status.MembershipStatus.ACTIVE, removed.getStatus());
        verify(audit).record(eq(com.sanigest.company.enums.action.AuditAction.INVITATION_ACCEPTED), eq(USER), eq(10L), eq(USER),
            eq("INVITATION"), eq(INVITATION), any());
        verify(audit).record(eq(com.sanigest.company.enums.action.AuditAction.MEMBER_REJOINED), eq(USER), eq(10L), eq(USER),
            eq("MEMBERSHIP"), eq(removed.getId()), any());
    }

    @Test
    void suspendedMemberCannotUseAnInvitationToBypassTheSuspension() {
        var invitation = pending("accountant@example.com");
        var suspended = new CompanyMembership(invitation.getCompany(), USER, CompanyRole.VIEWER);
        suspended.suspend();
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));
        when(memberships.findByCompanyIdAndUserIdForUpdate(10L, USER)).thenReturn(Optional.of(suspended));

        assertCode(ErrorCode.PERMISSION_DENIED, () -> service.acceptInvitation(command(TOKEN), IDENTITY));
        assertEquals(InvitationStatus.PENDING, invitation.getStatus());
        assertEquals(CompanyRole.VIEWER, suspended.getRole());
        verify(memberships, never()).saveAndFlush(any());
        verifyNoInteractions(audit);
    }

    @Test
    void activeMemberIsAConflictAndTheRoleIsNotChanged() {
        var invitation = pending("accountant@example.com");
        var active = new CompanyMembership(invitation.getCompany(), USER, CompanyRole.VIEWER);
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));
        when(memberships.findByCompanyIdAndUserIdForUpdate(10L, USER)).thenReturn(Optional.of(active));

        var exception = assertCode(ErrorCode.ALREADY_EXISTS, () -> service.acceptInvitation(command(TOKEN), IDENTITY));
        assertEquals(InvitationErrors.ALREADY_MEMBER, exception.getMessage());
        assertEquals(CompanyRole.VIEWER, active.getRole());
    }

    @Test
    void invitationAcceptedByAnotherUserIsAConflict() {
        var invitation = pending("accountant@example.com");
        invitation.markAccepted(UUID.randomUUID(), NOW.minusSeconds(60));
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));

        var exception = assertCode(ErrorCode.ALREADY_EXISTS, () -> service.acceptInvitation(command(TOKEN), IDENTITY));
        assertEquals(InvitationErrors.ALREADY_ACCEPTED, exception.getMessage());
        verify(memberships, never()).saveAndFlush(any());
    }

    @Test
    void uniqueViolationFromAConcurrentInsertIsAConflict() {
        var invitation = pending("accountant@example.com");
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));
        when(memberships.findByCompanyIdAndUserIdForUpdate(10L, USER)).thenReturn(Optional.empty());
        when(memberships.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup",
            new ConstraintViolationException("dup", null, CompanyMembership.COMPANY_USER_UNIQUE_CONSTRAINT)));

        var exception = assertCode(ErrorCode.ALREADY_EXISTS, () -> service.acceptInvitation(command(TOKEN), IDENTITY));
        assertEquals(InvitationErrors.ALREADY_MEMBER, exception.getMessage());
    }

    @Test
    void otherIntegrityViolationsPropagate() {
        var invitation = pending("accountant@example.com");
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));
        when(memberships.findByCompanyIdAndUserIdForUpdate(10L, USER)).thenReturn(Optional.empty());
        when(memberships.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("another"));

        assertThrows(DataIntegrityViolationException.class, () -> service.acceptInvitation(command(TOKEN), IDENTITY));
    }

    @Test
    void versionConflictIsAConflict() {
        var invitation = pending("accountant@example.com");
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));
        when(memberships.findByCompanyIdAndUserIdForUpdate(10L, USER)).thenReturn(Optional.empty());
        when(memberships.saveAndFlush(any())).thenThrow(new ObjectOptimisticLockingFailureException(CompanyInvitation.class, INVITATION));

        assertCode(ErrorCode.ALREADY_EXISTS, () -> service.acceptInvitation(command(TOKEN), IDENTITY));
    }

    /** After a synchronized email change: the UUID is the same, but the current email is another one. */
    private static final CurrentUserIdentity AFTER_EMAIL_CHANGE =
        new CurrentUserIdentity(USER, "contadora.nueva@example.com", true);

    @Test
    void afterAnEmailChangeAnInvitationToTheOldEmailCannotBeAccepted() {
        var invitation = pending("accountant@example.com");
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));

        assertCode(ErrorCode.PERMISSION_DENIED, () -> service.acceptInvitation(command(TOKEN), AFTER_EMAIL_CHANGE));

        assertEquals(InvitationStatus.PENDING, invitation.getStatus(), "It is neither reassigned nor consumed");
        verify(memberships, never()).saveAndFlush(any());
    }

    @Test
    void afterAnEmailChangeAnInvitationToTheNewEmailIsAcceptedWithTheSameInternalId() {
        var invitation = pending("contadora.nueva@example.com");
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));
        when(memberships.findByCompanyIdAndUserIdForUpdate(10L, USER)).thenReturn(Optional.empty());
        when(memberships.saveAndFlush(any())).thenAnswer(invocation -> {
            CompanyMembership membership = invocation.getArgument(0);
            ReflectionTestUtils.setField(membership, "id", UUID.randomUUID());
            return invocation.getArgument(0);
        });

        service.acceptInvitation(command(TOKEN), AFTER_EMAIL_CHANGE);

        assertEquals(USER, invitation.getAcceptedBy(), "The membership is tied to the UUID, not to the email");
    }

    @Test
    void errorMessagesNeverContainTheTokenOrTheEmail() {
        var invitation = pending("otra@example.com");
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));

        var exception = assertCode(ErrorCode.PERMISSION_DENIED,
            () -> service.acceptInvitation(command(TOKEN), IDENTITY));
        assertFalse(exception.getMessage().contains(TOKEN));
        assertFalse(exception.getMessage().contains("@"));
        assertFalse(command(TOKEN).toString().contains(TOKEN));
    }

    private CompanyInvitation pending(String email) {
        var company = mock(Company.class);
        when(company.getId()).thenReturn(10L);
        var invitation = new CompanyInvitation(company, email, CompanyRole.ACCOUNTANT, tokens.hash(TOKEN), UUID.randomUUID(),
            NOW.minusSeconds(3600), NOW.plusSeconds(3600));
        ReflectionTestUtils.setField(invitation, "id", INVITATION); // JPA would assign it
        return invitation;
    }

    private static AcceptCompanyInvitationCommand command(String token) {
        return new AcceptCompanyInvitationCommand(INVITATION, token);
    }

    private static ServiceException assertCode(ErrorCode code, org.junit.jupiter.api.function.Executable call) {
        var exception = assertThrows(ServiceException.class, call);
        assertEquals(code, exception.getCode());
        return exception;
    }
}
