package com.sanigest.company.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.sanigest.company.dtos.AcceptCompanyInvitationCommand;
import com.sanigest.company.dtos.CurrentUserIdentity;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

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

/** Ramas de AcceptInvitationService sin base de datos. Las garantías transaccionales se prueban con PostgreSQL. */
class AcceptInvitationServiceTest {

    private static final String TOKEN = "Ab-_0123456789abcdefghijklmnopqrstuvwxyzABC";
    private static final UUID USER = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID INVITATION = UUID.fromString("7b52d0d8-13dc-40a3-a227-784ce970de01");
    private static final Instant NOW = Instant.parse("2026-12-14T16:00:00Z");
    private static final CurrentUserIdentity IDENTITY = new CurrentUserIdentity(USER, "Accountant@Example.com", true);

    private final CompanyInvitationRepository invitations = mock(CompanyInvitationRepository.class);
    private final CompanyMembershipRepository memberships = mock(CompanyMembershipRepository.class);
    private final InvitationTokenGenerator tokens = new InvitationTokenGenerator();
    private final AcceptInvitationService service = new AcceptInvitationService(invitations, memberships, tokens,
        Clock.fixed(NOW, ZoneOffset.UTC));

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
        when(memberships.findByCompanyIdAndUserId(10L, USER)).thenReturn(Optional.empty());
        when(memberships.saveAndFlush(any())).thenAnswer(i -> {
            CompanyMembership membership = i.getArgument(0);
            ReflectionTestUtils.setField(membership, "id", UUID.randomUUID()); // lo asignaría JPA
            return i.getArgument(0);
        });

        var result = service.acceptInvitation(command(TOKEN), IDENTITY);

        assertEquals(InvitationStatus.ACCEPTED, invitation.getStatus());
        assertEquals(USER, invitation.getAcceptedBy());
        assertEquals(NOW, invitation.getAcceptedAt());
        assertEquals(CompanyRole.ACCOUNTANT, result.role(), "El rol sale de la invitación");
        assertFalse(result.replayed());
        verify(invitations).saveAndFlush(invitation);
    }

    @Test
    void invitationAcceptedByAnotherUserIsAConflict() {
        var invitation = pending("accountant@example.com");
        invitation.markAccepted(UUID.randomUUID(), NOW.minusSeconds(60));
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));

        var e = assertCode(ErrorCode.ALREADY_EXISTS, () -> service.acceptInvitation(command(TOKEN), IDENTITY));
        assertEquals(AcceptInvitationService.ALREADY_ACCEPTED, e.getMessage());
        verify(memberships, never()).saveAndFlush(any());
    }

    @Test
    void uniqueViolationFromAConcurrentInsertIsAConflict() {
        var invitation = pending("accountant@example.com");
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));
        when(memberships.findByCompanyIdAndUserId(10L, USER)).thenReturn(Optional.empty());
        when(memberships.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup",
            new ConstraintViolationException("dup", null, CompanyMembership.COMPANY_USER_UNIQUE_CONSTRAINT)));

        var e = assertCode(ErrorCode.ALREADY_EXISTS, () -> service.acceptInvitation(command(TOKEN), IDENTITY));
        assertEquals(AcceptInvitationService.ALREADY_MEMBER, e.getMessage());
    }

    @Test
    void otherIntegrityViolationsPropagate() {
        var invitation = pending("accountant@example.com");
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));
        when(memberships.findByCompanyIdAndUserId(10L, USER)).thenReturn(Optional.empty());
        when(memberships.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("otra"));

        assertThrows(DataIntegrityViolationException.class, () -> service.acceptInvitation(command(TOKEN), IDENTITY));
    }

    @Test
    void versionConflictIsAConflict() {
        var invitation = pending("accountant@example.com");
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));
        when(memberships.findByCompanyIdAndUserId(10L, USER)).thenReturn(Optional.empty());
        when(memberships.saveAndFlush(any())).thenThrow(new ObjectOptimisticLockingFailureException(CompanyInvitation.class, INVITATION));

        assertCode(ErrorCode.ALREADY_EXISTS, () -> service.acceptInvitation(command(TOKEN), IDENTITY));
    }

    @Test
    void errorMessagesNeverContainTheTokenOrTheEmail() {
        var invitation = pending("otra@example.com");
        when(invitations.findByIdForUpdate(INVITATION)).thenReturn(Optional.of(invitation));

        var e = assertCode(ErrorCode.PERMISSION_DENIED, () -> service.acceptInvitation(command(TOKEN), IDENTITY));
        assertFalse(e.getMessage().contains(TOKEN));
        assertFalse(e.getMessage().contains("@"));
        assertFalse(command(TOKEN).toString().contains(TOKEN));
    }

    private CompanyInvitation pending(String email) {
        var company = mock(Company.class);
        when(company.getId()).thenReturn(10L);
        var invitation = new CompanyInvitation(company, email, CompanyRole.ACCOUNTANT, tokens.hash(TOKEN), UUID.randomUUID(),
            NOW.minusSeconds(3600), NOW.plusSeconds(3600));
        ReflectionTestUtils.setField(invitation, "id", INVITATION); // lo asignaría JPA
        return invitation;
    }

    private static AcceptCompanyInvitationCommand command(String token) {
        return new AcceptCompanyInvitationCommand(INVITATION, token);
    }

    private static ServiceException assertCode(ErrorCode code, org.junit.jupiter.api.function.Executable call) {
        var e = assertThrows(ServiceException.class, call);
        assertEquals(code, e.getCode());
        return e;
    }
}
