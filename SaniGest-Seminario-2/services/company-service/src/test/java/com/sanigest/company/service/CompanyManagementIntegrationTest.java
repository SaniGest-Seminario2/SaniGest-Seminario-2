package com.sanigest.company.service;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.config.InvitationConfig;
import com.sanigest.company.dtos.AcceptCompanyInvitationCommand;
import com.sanigest.company.dtos.CompanySettingsValues;
import com.sanigest.company.dtos.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.CurrentUserIdentity;
import com.sanigest.company.dtos.InvitationQuery;
import com.sanigest.company.dtos.MemberQuery;
import com.sanigest.company.dtos.MyCompanyView;
import com.sanigest.company.dtos.PageQuery;
import com.sanigest.company.dtos.UpdateCompanySettingsCommand;
import com.sanigest.company.entity.Company;
import com.sanigest.company.exceptions.InvitationErrors;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.CompanyType;
import com.sanigest.company.enums.EconomicActivity;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.enums.MembershipStatus;
import com.sanigest.company.enums.TaxForm;
import com.sanigest.company.exceptions.InvitationStateException;
import com.sanigest.company.policy.CompanyRoleDelegationPolicy;
import com.sanigest.company.policy.MembershipManagementPolicy;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.security.ConfiguredInvitationEncryptionKeyProvider;
import com.sanigest.company.security.InvitationTokenEncryptionService;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.support.MutableClock;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import com.sanigest.outbox.OutboxAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Management of members, invitations, ownership transfer and auditing against a real PostgreSQL (single OWNER
 * index, audit triggers, locks). Without the test transaction: each call commits its own.
 */
@Testcontainers
@DataJpaTest(properties = {
    InvitationOutboxTestSupport.TEST_KEY_PROPERTY,
    InvitationOutboxTestSupport.TEST_KEY_ID_PROPERTY,
    "company.invitation.resend-cooldown=60s",
    "company.invitation.max-resends=2"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(OutboxAutoConfiguration.class)
@Import({
    MembershipManagementService.class, InvitationManagementService.class, CompanyQueryService.class, CompanySettingsService.class,
    CompanyInvitationService.class, AcceptInvitationService.class, AuditTrail.class, InvitationDeliveryOutbox.class,
    CompanyAuthorizationService.class, com.sanigest.company.service.SubscriptionAccess.class, CompanyRoleDelegationPolicy.class, MembershipManagementPolicy.class,
    InvitationTokenGenerator.class, InvitationConfig.class, ConfiguredInvitationEncryptionKeyProvider.class,
    InvitationTokenEncryptionService.class,
    MonthClosingService.class, com.sanigest.company.repository.MonthClosingRepository.class,
    TaxFilingService.class, com.sanigest.company.repository.TaxFilingRepository.class,
    CompanyManagementIntegrationTest.Beans.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class CompanyManagementIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    @TestConfiguration
    static class Beans {
        @Bean
        MutableClock clock() {
            return new MutableClock(Instant.now().truncatedTo(ChronoUnit.MICROS));
        }
    }

    private static final PageQuery FIRST_PAGE = PageQuery.of(0, 0);

    @Autowired private MembershipManagementService members;
    @Autowired private InvitationManagementService invitationManagement;
    @Autowired private CompanyQueryService queries;
    @Autowired private CompanySettingsService settings;
    @Autowired private MonthClosingService months;
    @Autowired private TaxFilingService filings;
    @Autowired private CompanyInvitationService invitations;
    @Autowired private AcceptInvitationService acceptance;
    @Autowired private CompanyRepository companies;
    @Autowired private CompanyMembershipRepository memberships;
    @Autowired private ConfiguredInvitationEncryptionKeyProvider keys;
    @Autowired private MutableClock clock;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void realTime() {
        clock.set(Instant.now().truncatedTo(ChronoUnit.MICROS));
    }

    // --- Month close -------------------------------------------------------------------------------------------

    @Test
    void closingAMonthClosesTheEarlierOnesAndReopeningOneReopensTheLaterOnes() {
        // December 1 at 03:00 UTC: in Santo Domingo it is still November 30.
        clock.set(Instant.parse("2026-12-01T03:00:00Z"));
        var f = fixture();
        var october = java.time.YearMonth.of(2026, 10);
        var november = october.plusMonths(1);
        assertEquals(october, months.get(f.id(), f.owner).lastClosableMonth());
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> months.close(f.id(), f.owner, november));

        clock.set(Instant.parse("2026-12-01T05:00:00Z"));
        assertEquals("2026-11-30", months.close(f.id(), f.owner, november).closedThrough().toString());
        assertCode(ErrorCode.ALREADY_EXISTS, () -> months.close(f.id(), f.owner, november));
        assertCode(ErrorCode.ALREADY_EXISTS, () -> months.close(f.id(), f.owner, october));
        assertCode(ErrorCode.ALREADY_EXISTS, () -> months.reopen(f.id(), f.owner, november.plusMonths(1), "Un motivo"));

        var reopened = months.reopen(f.id(), f.owner, october, "Un motivo");
        assertEquals("2026-09-30", reopened.closedThrough().toString());
        assertEquals(List.of(false, true), reopened.events().stream().map(e -> e.closed()).toList());
        assertEquals("Un motivo", reopened.events().getFirst().reason());
        assertCode(ErrorCode.ALREADY_EXISTS, () -> months.reopen(f.id(), f.owner, november, "Un motivo"));
        assertEquals(List.of("MONTH_CLOSED closedThrough=2026-11-30", "MONTH_REOPENED closedThrough=2026-09-30"),
            jdbc.queryForList("SELECT action || ' ' || details FROM audit_events WHERE company_id = ? "
                + "AND target_type = 'MONTH' ORDER BY action", String.class, f.id()));
    }

    @Test
    void theAccountantClosesButDoesNotReopenAndTheViewerOnlyLooks() {
        var f = fixture();
        var month = java.time.YearMonth.of(2026, 1);
        UUID accountant = member(f.company, CompanyRole.ACCOUNTANT);
        UUID viewer = member(f.company, CompanyRole.VIEWER);
        assertCode(ErrorCode.PERMISSION_DENIED, () -> months.close(f.id(), viewer, month));
        months.close(f.id(), accountant, month);
        assertEquals("2026-01-31", months.get(f.id(), viewer).closedThrough().toString());
        assertCode(ErrorCode.PERMISSION_DENIED, () -> months.reopen(f.id(), accountant, month, "Un motivo"));
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> months.get(f.id(), member(f.company, CompanyRole.CASHIER)));
        months.reopen(f.id(), member(f.company, CompanyRole.ADMIN), month, "Un motivo");
    }

    // --- Filed returns -------------------------------------------------------------------------------

    @Test
    void aFilingIsMarkedOnceUndoneAndKeptInTheHistory() {
        // In Santo Domingo it is still December 15.
        clock.set(Instant.parse("2026-12-16T03:00:00Z"));
        var f = fixture();
        UUID accountant = member(f.company, CompanyRole.ACCOUNTANT);
        var november = java.time.YearMonth.of(2026, 11);
        var today = java.time.LocalDate.of(2026, 12, 15);

        assertCode(ErrorCode.INVALID_ARGUMENT, () -> filings.mark(f.id(), accountant, november.plusMonths(1), TaxForm.F606, today));
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> filings.mark(f.id(), accountant, november, TaxForm.F606, today.plusDays(1)));
        assertCode(ErrorCode.INVALID_ARGUMENT,
            () -> filings.mark(f.id(), accountant, november, TaxForm.F606, november.atEndOfMonth()));

        filings.mark(f.id(), accountant, november, TaxForm.F606, today);
        assertCode(ErrorCode.ALREADY_EXISTS, () -> filings.mark(f.id(), f.owner, november, TaxForm.F606, today));
        var both = filings.mark(f.id(), f.owner, november, TaxForm.IT1, today.minusDays(1));
        assertEquals(List.of(TaxForm.F606, TaxForm.IT1), both.filings().stream().map(e -> e.form()).toList());
        assertEquals(accountant, both.filings().getFirst().actorId());

        var undone = filings.undo(f.id(), accountant, november, TaxForm.F606);
        assertCode(ErrorCode.ALREADY_EXISTS, () -> filings.undo(f.id(), accountant, november, TaxForm.F606));
        assertEquals(List.of(TaxForm.IT1), undone.filings().stream().map(e -> e.form()).toList());
        assertEquals(3, undone.events().size());
        assertEquals(null, undone.events().getFirst().filedOn());
        assertTrue(filings.get(f.id(), f.owner, november.minusMonths(1)).events().isEmpty(), "Each month, its own");
        // It can be marked again, with another date.
        filings.mark(f.id(), accountant, november, TaxForm.F606, today.minusDays(3));
        assertEquals(List.of("TAX_FILED form=606,filedOn=2026-12-12", "TAX_FILED form=606,filedOn=2026-12-15",
                "TAX_FILED form=IT1,filedOn=2026-12-14", "TAX_FILING_UNDONE form=606"),
            jdbc.queryForList("SELECT action || ' ' || details FROM audit_events WHERE company_id = ? "
                + "AND target_type = 'MONTH' ORDER BY action, details", String.class, f.id()));
    }

    @Test
    void whoOnlyReadsReportsSeesTheFilingsButDoesNotMarkThem() {
        clock.set(Instant.parse("2026-12-16T03:00:00Z"));
        var f = fixture();
        var month = java.time.YearMonth.of(2026, 11);
        var day = java.time.LocalDate.of(2026, 12, 10);
        UUID viewer = member(f.company, CompanyRole.VIEWER);
        filings.mark(f.id(), f.owner, month, TaxForm.F608, day);
        assertEquals(1, filings.get(f.id(), viewer, month).filings().size());
        assertCode(ErrorCode.PERMISSION_DENIED, () -> filings.mark(f.id(), viewer, month, TaxForm.F606, day));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> filings.undo(f.id(), viewer, month, TaxForm.F608));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> filings.get(f.id(), member(f.company, CompanyRole.CASHIER), month));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> filings.get(f.id(), UUID.randomUUID(), month));
    }

    // --- Members ------------------------------------------------------------------------------------------------

    @Test
    void ownerChangesRolesSuspendsReactivatesAndRemovesAndEveryChangeIsAudited() {
        var f = fixture();
        UUID cashier = member(f.company, CompanyRole.CASHIER);

        assertEquals(CompanyRole.BILLER, members.updateRole(f.id(), f.owner, cashier, CompanyRole.BILLER).role());
        clock.advance(Duration.ofSeconds(1));
        assertEquals(MembershipStatus.SUSPENDED, members.suspend(f.id(), f.owner, cashier).status());
        clock.advance(Duration.ofSeconds(1));
        assertEquals(MembershipStatus.ACTIVE, members.reactivate(f.id(), f.owner, cashier).status());
        clock.advance(Duration.ofSeconds(1));
        assertEquals(MembershipStatus.INACTIVE, members.remove(f.id(), f.owner, cashier).status());

        assertEquals(List.of("MEMBER_ROLE_CHANGED", "MEMBER_SUSPENDED", "MEMBER_REACTIVATED", "MEMBER_REMOVED"),
            jdbc.queryForList("SELECT action FROM audit_events WHERE company_id = ? AND target_user_id = ? "
                + "ORDER BY occurred_at", String.class, f.id(), cashier));
        var row = jdbc.queryForMap("SELECT * FROM audit_events WHERE company_id = ? AND action = 'MEMBER_ROLE_CHANGED'",
            f.id());
        assertEquals(f.owner, row.get("actor_user_id"));
        assertEquals("SUCCESS", row.get("outcome"));
        assertEquals("company-service", row.get("actor_service"));
        assertEquals("fromRole=CASHIER,toRole=BILLER", row.get("details"));
    }

    @Test
    void repeatedStatusChangesAreIdempotentAndAuditedOnce() {
        var f = fixture();
        UUID viewer = member(f.company, CompanyRole.VIEWER);

        members.suspend(f.id(), f.owner, viewer);
        members.suspend(f.id(), f.owner, viewer);
        members.remove(f.id(), f.owner, viewer);
        members.remove(f.id(), f.owner, viewer);
        members.updateRole(f.id(), f.owner, member(f.company, CompanyRole.CASHIER), CompanyRole.CASHIER);

        assertEquals(2, auditCount(f.id(), null));
    }

    @Test
    void adminCannotManageAdminsOwnerOrThemselvesAndOperationalRolesCannotManageAnyone() {
        var f = fixture();
        UUID admin = member(f.company, CompanyRole.ADMIN);
        UUID otherAdmin = member(f.company, CompanyRole.ADMIN);
        UUID cashier = member(f.company, CompanyRole.CASHIER);
        UUID viewer = member(f.company, CompanyRole.VIEWER);

        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.suspend(f.id(), admin, otherAdmin));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.suspend(f.id(), admin, f.owner));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.remove(f.id(), admin, admin));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.updateRole(f.id(), admin, cashier, CompanyRole.ADMIN));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.updateRole(f.id(), viewer, cashier, CompanyRole.VIEWER));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.remove(f.id(), cashier, viewer));
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> members.updateRole(f.id(), f.owner, cashier, CompanyRole.OWNER));

        assertEquals(CompanyRole.VIEWER, members.updateRole(f.id(), admin, cashier, CompanyRole.VIEWER).role());
        assertEquals(1, auditCount(f.id(), null));
        assertEquals(MembershipStatus.ACTIVE, statusOf(f.id(), otherAdmin));
    }

    @Test
    void ownerCannotBeSuspendedRemovedOrDemotedAndAlwaysRemainsTheOnlyOwner() {
        var f = fixture();

        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.suspend(f.id(), f.owner, f.owner));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.remove(f.id(), f.owner, f.owner));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.updateRole(f.id(), f.owner, f.owner, CompanyRole.ADMIN));

        assertEquals(1, ownerCount(f.id()));
        assertEquals(MembershipStatus.ACTIVE, statusOf(f.id(), f.owner));
    }

    @Test
    void suspendedActorLosesManagementRightsImmediately() {
        var f = fixture();
        UUID admin = member(f.company, CompanyRole.ADMIN);
        UUID viewer = member(f.company, CompanyRole.VIEWER);
        members.suspend(f.id(), f.owner, admin);

        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.suspend(f.id(), admin, viewer));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.list(f.id(), admin, new MemberQuery(FIRST_PAGE, null, null)));
        assertFalse(queries.checkPermissions(f.id(), admin, List.of(CompanyPermission.MEMBERS_READ)).allowed());
    }

    @Test
    void unknownOrRemovedTargetIsNotFoundButOnlyForAuthorizedActors() {
        var f = fixture();
        UUID removed = member(f.company, CompanyRole.VIEWER);
        members.remove(f.id(), f.owner, removed);
        UUID stranger = UUID.randomUUID();

        assertCode(ErrorCode.NOT_FOUND, () -> members.suspend(f.id(), f.owner, UUID.randomUUID()));
        assertCode(ErrorCode.NOT_FOUND, () -> members.suspend(f.id(), f.owner, removed));
        // Whoever is not a member gets the generic denial, whether the target exists or not.
        var a = assertCode(ErrorCode.PERMISSION_DENIED, () -> members.suspend(f.id(), stranger, removed));
        var b = assertCode(ErrorCode.PERMISSION_DENIED, () -> members.suspend(f.id(), stranger, UUID.randomUUID()));
        var c = assertCode(ErrorCode.PERMISSION_DENIED, () -> members.suspend(999_999L, stranger, UUID.randomUUID()));
        assertEquals(a.getMessage(), b.getMessage());
        assertEquals(a.getMessage(), c.getMessage());
    }

    @Test
    void membersAreListedPerCompanyWithPaginationAndFilters() {
        var f = fixture();
        var other = fixture();
        for (int i = 0; i < 4; i++) {
            member(f.company, CompanyRole.CASHIER);
        }
        UUID removed = member(f.company, CompanyRole.VIEWER);
        members.remove(f.id(), f.owner, removed);
        member(other.company, CompanyRole.CASHIER);

        var page = members.list(f.id(), f.owner, new MemberQuery(PageQuery.of(0, 2), null, null));
        assertEquals(5, page.totalElements(), "OWNER + 4 cashiers; the removed one does not appear by default");
        assertEquals(3, page.totalPages());
        assertEquals(2, page.items().size());
        assertTrue(page.items().stream().allMatch(m -> m.companyId().equals(f.id())));

        var cashiers = members.list(f.id(), f.owner, new MemberQuery(FIRST_PAGE, null, CompanyRole.CASHIER));
        assertEquals(4, cashiers.totalElements());
        var inactive = members.list(f.id(), f.owner, new MemberQuery(FIRST_PAGE, MembershipStatus.INACTIVE, null));
        assertEquals(List.of(removed), inactive.items().stream().map(m -> m.userId()).toList());

        assertCode(ErrorCode.INVALID_ARGUMENT, () -> PageQuery.of(0, PageQuery.MAX_SIZE + 1));
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> members.get(other.id(), f.owner, other.owner)); // BOLA: another company
    }

    // --- Ownership transfer --------------------------------------------------------------------------------

    @Test
    void transferMakesTheTargetTheOnlyOwnerAndTheFormerOwnerAnAdmin() {
        var f = fixture();
        UUID accountant = member(f.company, CompanyRole.ACCOUNTANT);

        var result = members.transferOwnership(f.id(), f.owner, accountant);

        assertEquals(CompanyRole.ADMIN, result.previousOwner().role());
        assertEquals(CompanyRole.OWNER, result.newOwner().role());
        assertEquals(1, ownerCount(f.id()));
        assertEquals(accountant.toString(), companies.findById(f.id()).orElseThrow().getOwnerId());
        assertEquals(1, auditCount(f.id(), "OWNERSHIP_TRANSFERRED"));
        // The former OWNER can no longer transfer or delete the company.
        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.transferOwnership(f.id(), f.owner, accountant));
        assertFalse(queries.checkPermissions(f.id(), f.owner, List.of(CompanyPermission.COMPANY_OWNERSHIP_TRANSFER)).allowed());
    }

    @Test
    void transferPreconditions() {
        var f = fixture();
        UUID admin = member(f.company, CompanyRole.ADMIN);
        UUID suspended = member(f.company, CompanyRole.VIEWER);
        members.suspend(f.id(), f.owner, suspended);

        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.transferOwnership(f.id(), admin, admin));
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> members.transferOwnership(f.id(), f.owner, f.owner));
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> members.transferOwnership(f.id(), f.owner, suspended));
        assertCode(ErrorCode.NOT_FOUND, () -> members.transferOwnership(f.id(), f.owner, UUID.randomUUID()));
        assertEquals(1, ownerCount(f.id()));
        assertEquals(0, auditCount(f.id(), "OWNERSHIP_TRANSFERRED"));
    }

    @Test
    void databaseRejectsASecondOwnerOrASuspendedOwner() {
        var f = fixture();
        UUID admin = member(f.company, CompanyRole.ADMIN);

        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
            "UPDATE company_memberships SET role = 'OWNER' WHERE company_id = ? AND user_id = ?", f.id(), admin));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
            "UPDATE company_memberships SET status = 'SUSPENDED' WHERE company_id = ? AND user_id = ?", f.id(), f.owner));
        assertEquals(1, ownerCount(f.id()));
    }

    // --- Invitations: revocation and resend ---------------------------------------------------------------------

    @Test
    void revokeIsIdempotentAuditedOnceAndTheLinkStopsWorking() {
        var f = fixture();
        UUID invitationId = invite(f, "revocar@example.com", CompanyRole.CASHIER);
        String token = latestToken(invitationId);

        assertEquals(InvitationStatus.REVOKED, invitationManagement.revoke(f.id(), f.owner, invitationId).status());
        assertEquals(InvitationStatus.REVOKED, invitationManagement.revoke(f.id(), f.owner, invitationId).status());

        assertEquals(1, auditCount(f.id(), "INVITATION_REVOKED"));
        assertThrows(InvitationStateException.class, () -> acceptance.acceptInvitation(
            new AcceptCompanyInvitationCommand(invitationId, token), recipient("revocar@example.com")));
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> invitationManagement.resend(f.id(), f.owner, invitationId));
    }

    // --- Invitations: declined by the recipient ---------------------------------------------------------------

    @Test
    void recipientDeclinesWithoutMembershipAndTheInvitationCannotBeAcceptedRevokedOrResentAfterwards() {
        var f = fixture();
        UUID invitationId = invite(f, "rechaza@example.com", CompanyRole.CASHIER);
        String token = latestToken(invitationId);
        var recipient = recipient("Rechaza@Example.com");

        var declined = invitationManagement.decline(invitationId, recipient);
        var replay = invitationManagement.decline(invitationId, recipient);

        assertEquals(InvitationStatus.DECLINED, declined.status());
        assertFalse(declined.replayed());
        assertTrue(replay.replayed(), "Repeating the rejection neither writes nor audits");
        assertEquals(declined.declinedAt(), replay.declinedAt());
        assertEquals(1, auditCount(f.id(), "INVITATION_DECLINED"));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM company_memberships WHERE company_id = ? AND user_id = ?",
            Integer.class, f.id(), recipient.userId()));
        var row = jdbc.queryForMap("SELECT status, declined_by, declined_at FROM company_invitations WHERE id = ?",
            invitationId);
        assertEquals("DECLINED", row.get("status"));
        assertEquals(recipient.userId(), row.get("declined_by"));
        assertNotNull(row.get("declined_at"));

        var stateError = assertThrows(InvitationStateException.class, () -> acceptance.acceptInvitation(
            new AcceptCompanyInvitationCommand(invitationId, token), recipient));
        assertEquals(InvitationStateException.Reason.DECLINED, stateError.getReason());
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> invitationManagement.revoke(f.id(), f.owner, invitationId));
        clock.advance(Duration.ofSeconds(61));
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> invitationManagement.resend(f.id(), f.owner, invitationId));
        assertEquals(InvitationStatus.DECLINED,
            invitationManagement.get(f.id(), f.owner, invitationId).status(), "The administrator sees the rejection");
        // Inviting again creates a new invitation (the unique index only counts PENDING).
        assertNotEquals(invitationId, invite(f, "rechaza@example.com", CompanyRole.CASHIER));
    }

    @Test
    void onlyTheCurrentVerifiedRecipientCanDeclineAndTheErrorRevealsNothing() {
        var f = fixture();
        UUID invitationId = invite(f, "destinatario@example.com", CompanyRole.VIEWER);

        var other = assertCode(ErrorCode.PERMISSION_DENIED,
            () -> invitationManagement.decline(invitationId, recipient("otro@example.com")));
        var missing = assertCode(ErrorCode.PERMISSION_DENIED,
            () -> invitationManagement.decline(UUID.randomUUID(), recipient("destinatario@example.com")));
        assertEquals(other.getMessage(), missing.getMessage(), "Same message: it does not reveal whether the invitation exists");
        assertCode(ErrorCode.PERMISSION_DENIED, () -> invitationManagement.decline(invitationId,
            new CurrentUserIdentity(UUID.randomUUID(), "destinatario@example.com", false)));

        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM company_invitations WHERE id = ?", String.class,
            invitationId));
        assertEquals(0, auditCount(f.id(), "INVITATION_DECLINED"));
    }

    @Test
    void declineRespectsExpirationAndTerminalStates() {
        var f = fixture();
        UUID expired = invite(f, "tarde@example.com", CompanyRole.VIEWER);
        UUID accepted = invite(f, "acepto@example.com", CompanyRole.VIEWER);
        var acceptor = recipient("acepto@example.com");
        acceptance.acceptInvitation(new AcceptCompanyInvitationCommand(accepted, latestToken(accepted)), acceptor);

        var acceptedError = assertThrows(InvitationStateException.class,
            () -> invitationManagement.decline(accepted, acceptor));
        assertEquals(InvitationStateException.Reason.ALREADY_ACCEPTED, acceptedError.getReason());

        clock.advance(Duration.ofDays(30));
        var expiredError = assertThrows(InvitationStateException.class,
            () -> invitationManagement.decline(expired, recipient("tarde@example.com")));
        assertEquals(InvitationStateException.Reason.EXPIRED, expiredError.getReason());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM company_memberships WHERE company_id = ? AND user_id = ?",
            Integer.class, f.id(), acceptor.userId()), "Declining does not touch an already created membership");
    }

    @Test
    void theDeclinedStateIsGuardedByTheDatabase() {
        var f = fixture();
        UUID invitationId = invite(f, "check@example.com", CompanyRole.VIEWER);

        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
            "UPDATE company_invitations SET status = 'DECLINED' WHERE id = ?", invitationId),
            "DECLINED requires declined_by and declined_at");
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
            "UPDATE company_invitations SET status = 'ARCHIVED' WHERE id = ?", invitationId),
            "Only the known statuses are allowed");
    }

    @Test
    void resendRotatesTheTokenAppendsANewDeliveryEventAndInvalidatesTheOldLink() {
        var f = fixture();
        UUID invitationId = invite(f, "reenviar@example.com", CompanyRole.VIEWER);
        String oldToken = latestToken(invitationId);
        String oldHash = hashOf(invitationId);

        clock.advance(Duration.ofSeconds(61));
        var view = invitationManagement.resend(f.id(), f.owner, invitationId);

        assertEquals(1, view.resendCount());
        assertNotEquals(oldHash, hashOf(invitationId));
        assertEquals(2, jdbc.queryForObject("SELECT count(DISTINCT id) FROM outbox_events WHERE aggregate_id = ?",
            Integer.class, invitationId.toString()), "A new event with another eventId; the contract stays at v1");
        String newToken = latestToken(invitationId);
        assertNotEquals(oldToken, newToken);
        assertEquals(1, auditCount(f.id(), "INVITATION_RESENT"));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM audit_events a WHERE a::text LIKE ? OR a::text LIKE ?",
            Integer.class, "%" + newToken + "%", "%reenviar@%"), "The audit stores neither tokens nor emails");

        var identity = recipient("reenviar@example.com");
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> acceptance.acceptInvitation(new AcceptCompanyInvitationCommand(invitationId, oldToken), identity));
        var accepted = acceptance.acceptInvitation(new AcceptCompanyInvitationCommand(invitationId, newToken), identity);
        assertEquals(CompanyRole.VIEWER, accepted.role());
    }

    private int closedEvents(UUID invitationId, String reason) {
        return jdbc.queryForObject("""
            SELECT count(*) FROM outbox_events
            WHERE aggregate_id = ? AND event_type = 'company.invitation.closed' AND payload #>> '{data,reason}' = ?
            """, Integer.class, invitationId.toString(), reason);
    }

    @Test
    void eachTerminalTransitionAppendsExactlyOneClosedEventAndReplaysAppendNone() {
        var f = fixture();
        UUID revoked = invite(f, "cierre-revocada@example.com", CompanyRole.CASHIER);
        UUID declined = invite(f, "cierre-rechazada@example.com", CompanyRole.CASHIER);
        UUID accepted = invite(f, "cierre-aceptada@example.com", CompanyRole.CASHIER);

        invitationManagement.revoke(f.id(), f.owner, revoked);
        invitationManagement.revoke(f.id(), f.owner, revoked);
        var decliner = recipient("cierre-rechazada@example.com");
        invitationManagement.decline(declined, decliner);
        invitationManagement.decline(declined, decliner);
        var acceptor = recipient("cierre-aceptada@example.com");
        var command = new AcceptCompanyInvitationCommand(accepted, latestToken(accepted));
        acceptance.acceptInvitation(command, acceptor);
        acceptance.acceptInvitation(command, acceptor);

        assertEquals(1, closedEvents(revoked, "REVOKED"));
        assertEquals(1, closedEvents(declined, "DECLINED"));
        assertEquals(1, closedEvents(accepted, "ACCEPTED"));
        assertEquals(0, jdbc.queryForObject("""
            SELECT count(*) FROM outbox_events WHERE event_type = 'company.invitation.closed'
              AND (payload::text LIKE '%@%' OR payload::text LIKE '%protectedToken%')
            """, Integer.class), "The closure event carries neither email nor token");
    }

    @Test
    void eachResendCarriesAStrictlyLaterExpirationThanThePreviousDelivery() {
        var f = fixture();
        UUID invitationId = invite(f, "vigencia@example.com", CompanyRole.VIEWER);
        clock.advance(Duration.ofSeconds(61));
        invitationManagement.resend(f.id(), f.owner, invitationId);
        clock.advance(Duration.ofSeconds(61));
        invitationManagement.resend(f.id(), f.owner, invitationId);

        List<String> expirations = jdbc.queryForList("""
            SELECT payload #>> '{data,expiresAt}' FROM outbox_events
            WHERE aggregate_id = ? AND event_type = 'company.invitation.created' ORDER BY created_at
            """, String.class, invitationId.toString());
        assertEquals(3, expirations.size());
        for (int i = 1; i < expirations.size(); i++) {
            assertTrue(Instant.parse(expirations.get(i)).isAfter(Instant.parse(expirations.get(i - 1))),
                "The validity is the delivery version: it grows on each resend " + expirations);
        }
    }

    @Test
    void resendRespectsTheCooldownAndTheMaximumWithoutSideEffects() {
        var f = fixture();
        UUID invitationId = invite(f, "limite@example.com", CompanyRole.VIEWER);

        assertCode(ErrorCode.RESOURCE_EXHAUSTED, () -> invitationManagement.resend(f.id(), f.owner, invitationId));
        clock.advance(Duration.ofSeconds(61));
        invitationManagement.resend(f.id(), f.owner, invitationId);
        assertCode(ErrorCode.RESOURCE_EXHAUSTED, () -> invitationManagement.resend(f.id(), f.owner, invitationId));
        clock.advance(Duration.ofSeconds(61));
        invitationManagement.resend(f.id(), f.owner, invitationId);
        clock.advance(Duration.ofSeconds(61));
        var e = assertCode(ErrorCode.RESOURCE_EXHAUSTED, () -> invitationManagement.resend(f.id(), f.owner, invitationId));
        assertEquals(InvitationErrors.MAX_RESENDS, e.getMessage());

        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ?", Integer.class,
            invitationId.toString()), "Creation + 2 resends; the rejected ones generate no email");
    }

    @Test
    void expiredInvitationIsReportedAsExpiredAndCannotBeResent() {
        var f = fixture();
        UUID invitationId = invite(f, "vencida@example.com", CompanyRole.VIEWER);
        clock.advance(Duration.ofHours(49));

        assertEquals(InvitationStatus.EXPIRED, invitationManagement.get(f.id(), f.owner, invitationId).status());
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> invitationManagement.resend(f.id(), f.owner, invitationId));
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> invitationManagement.revoke(f.id(), f.owner, invitationId));
        var expired = invitationManagement.list(f.id(), f.owner,
            new InvitationQuery(FIRST_PAGE, InvitationStatus.EXPIRED, null, null, null));
        assertEquals(List.of(invitationId), expired.items().stream().map(i -> i.invitationId()).toList());
    }

    @Test
    void adminCannotRevokeOrResendAnAdminInvitationCreatedByTheOwner() {
        var f = fixture();
        UUID admin = member(f.company, CompanyRole.ADMIN);
        UUID invitationId = invite(f, "nuevo-admin@example.com", CompanyRole.ADMIN);
        clock.advance(Duration.ofSeconds(61));

        assertCode(ErrorCode.PERMISSION_DENIED, () -> invitationManagement.revoke(f.id(), admin, invitationId));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> invitationManagement.resend(f.id(), admin, invitationId));
        assertEquals(InvitationStatus.PENDING, invitationManagement.get(f.id(), admin, invitationId).status());
    }

    @Test
    void invitationsAreScopedToTheirCompany() {
        var f = fixture();
        var other = fixture();
        UUID foreign = invite(other, "ajena@example.com", CompanyRole.VIEWER);

        // f.owner is OWNER in their company, but the invitation belongs to another one: it does not exist in this scope.
        assertCode(ErrorCode.NOT_FOUND, () -> invitationManagement.get(f.id(), f.owner, foreign));
        assertCode(ErrorCode.NOT_FOUND, () -> invitationManagement.revoke(f.id(), f.owner, foreign));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> invitationManagement.get(other.id(), f.owner, foreign));
        assertEquals(0, invitationManagement.list(f.id(), f.owner,
            new InvitationQuery(FIRST_PAGE, null, null, "ajena@example.com", null)).totalElements());
    }

    @Test
    void recipientSeesOnlyPendingCurrentInvitationsForTheirVerifiedEmail() {
        var a = fixture();
        var b = fixture();
        invite(a, "persona@example.com", CompanyRole.VIEWER);
        invite(b, "persona@example.com", CompanyRole.CASHIER);
        UUID revoked = invite(b, "otra@example.com", CompanyRole.VIEWER);
        invitationManagement.revoke(b.id(), b.owner, revoked);

        var mine = invitationManagement.listForRecipient(recipient("  Persona@Example.com "));
        assertEquals(2, mine.size());
        assertCode(ErrorCode.PERMISSION_DENIED, () -> invitationManagement.listForRecipient(
            new CurrentUserIdentity(UUID.randomUUID(), "persona@example.com", false)));
    }

    // --- Queries -----------------------------------------------------------------------------------------------

    @Test
    void myCompaniesMembershipAndPermissions() {
        var f = fixture();
        var g = fixture();
        UUID user = member(f.company, CompanyRole.CASHIER);
        memberships.saveAndFlush(new CompanyMembership(g.company, user, CompanyRole.VIEWER));
        members.suspend(g.id(), g.owner, user);

        var mine = queries.listMyCompanies(user);
        assertEquals(2, mine.size(), "The suspended ones are shown to explain the access");
        assertEquals(MembershipStatus.SUSPENDED, queries.getMyMembership(g.id(), user).status());
        assertCode(ErrorCode.PERMISSION_DENIED, () -> queries.getMyPermissions(g.id(), user));

        var permissions = queries.getMyPermissions(f.id(), user);
        assertEquals(CompanyRole.CASHIER, permissions.role());
        assertFalse(permissions.permissions().contains(CompanyPermission.MEMBERS_UPDATE_ROLE));

        var check = queries.checkPermissions(f.id(), user,
            List.of(CompanyPermission.COMPANY_READ, CompanyPermission.MEMBERS_REMOVE));
        assertFalse(check.allowed());
        assertTrue(check.decisions().get(CompanyPermission.COMPANY_READ));
        assertFalse(check.decisions().get(CompanyPermission.MEMBERS_REMOVE));

        members.remove(f.id(), f.owner, user);
        assertEquals(1, queries.listMyCompanies(user).size());
        assertCode(ErrorCode.PERMISSION_DENIED, () -> queries.getMyMembership(f.id(), user));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> queries.getCompany(f.id(), user));
    }

    /** The application uses it for whoever has not chosen a language: it is that of the country until the company saves another. */
    @Test
    void eachCompanyIsListedWithItsOwnLanguage() {
        UUID user = UUID.randomUUID();
        var dominican = company("DO", user);
        var american = company("US", user);
        var changed = company("DO", user);
        var values = settings.get(changed.getId(), user).values();
        var general = values.general();
        assertEquals("es-DO", general.language());
        settings.update(changed.getId(), user, new UpdateCompanySettingsCommand(0, new CompanySettingsValues(
            new CompanySettingsValues.General("en-US", general.timezone(), general.fiscalYearStartMonth(),
                general.quantityDecimals()), values.fiscal(), values.finance(), values.inventory(), values.documents())));

        var languages = queries.listMyCompanies(user).stream()
            .collect(Collectors.toMap(MyCompanyView::companyId, MyCompanyView::language));

        assertEquals(Map.of(dominican.getId(), "es-DO", american.getId(), "en-US", changed.getId(), "en-US"), languages);
        assertEquals("en-US", settings.get(american.getId(), user).values().general().language());
    }

    /** Another country has another tax authority: its owner keeps everything except the DGII's modules. */
    @Test
    void onlyADominicanCompanyHasTheDgiiModules() {
        UUID user = UUID.randomUUID();
        var dominican = company("DO", user).getId();
        var american = company("US", user).getId();
        var month = java.time.YearMonth.from(clock.instant().atZone(java.time.ZoneId.of("America/Santo_Domingo"))).minusMonths(1);

        var expected = new java.util.HashSet<>(queries.getMyPermissions(dominican, user).permissions());
        assertTrue(expected.remove(CompanyPermission.DGII_MODULES));
        assertEquals(expected, new java.util.HashSet<>(queries.getMyPermissions(american, user).permissions()));

        assertEquals(0, filings.get(dominican, user, month).filings().size());
        assertCode(ErrorCode.PERMISSION_DENIED, () -> filings.get(american, user, month));
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> filings.mark(american, user, month, TaxForm.values()[0], month.plusMonths(1).atDay(1)));
    }

    @Test
    void removedMemberRejoinsThroughANewInvitation() {
        var f = fixture();
        UUID user = UUID.randomUUID();
        memberships.saveAndFlush(new CompanyMembership(f.company, user, CompanyRole.ADMIN));
        members.remove(f.id(), f.owner, user);

        UUID invitationId = invite(f, "vuelve@example.com", CompanyRole.VIEWER);
        var accepted = acceptance.acceptInvitation(new AcceptCompanyInvitationCommand(invitationId, latestToken(invitationId)),
            new CurrentUserIdentity(user, "vuelve@example.com", true));

        assertEquals(CompanyRole.VIEWER, accepted.role(), "They come back with the invitation's role, not the previous one");
        assertEquals(MembershipStatus.ACTIVE, statusOf(f.id(), user));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM company_memberships WHERE company_id = ? AND user_id = ?",
            Integer.class, f.id(), user));
        assertEquals(1, auditCount(f.id(), "MEMBER_REJOINED"));
    }

    // --- Auditing ----------------------------------------------------------------------------------------------

    @Test
    void auditTrailIsAppendOnly() {
        var f = fixture();
        members.suspend(f.id(), f.owner, member(f.company, CompanyRole.VIEWER));
        assertTrue(auditCount(f.id(), null) >= 1);

        assertThrows(DataAccessException.class, () -> jdbc.update("UPDATE audit_events SET details = 'x'"));
        assertThrows(DataAccessException.class, () -> jdbc.update("DELETE FROM audit_events"));
        assertThrows(DataAccessException.class, () -> jdbc.execute("TRUNCATE audit_events"));
        assertTrue(auditCount(f.id(), null) >= 1);
    }

    @Test
    void auditIsWrittenInTheSameTransactionSoADeniedOperationLeavesNoTrace() {
        var f = fixture();
        UUID viewer = member(f.company, CompanyRole.VIEWER);
        UUID cashier = member(f.company, CompanyRole.CASHIER);

        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.suspend(f.id(), viewer, cashier));
        assertEquals(0, auditCount(f.id(), null));
    }

    // --- Concurrency ------------------------------------------------------------------------------------------

    @Test
    void concurrentRevokeAndAcceptHaveExactlyOneWinner() throws Exception {
        for (int round = 0; round < 5; round++) {
            var f = fixture();
            String email = "carrera" + round + "@example.com";
            UUID invitationId = invite(f, email, CompanyRole.VIEWER);
            String token = latestToken(invitationId);
            UUID user = UUID.randomUUID();

            var outcomes = race(
                () -> invitationManagement.revoke(f.id(), f.owner, invitationId),
                () -> acceptance.acceptInvitation(new AcceptCompanyInvitationCommand(invitationId, token),
                    new CurrentUserIdentity(user, email, true)));

            String status = jdbc.queryForObject("SELECT status FROM company_invitations WHERE id = ?", String.class,
                invitationId);
            int membershipsOfUser = jdbc.queryForObject(
                "SELECT count(*) FROM company_memberships WHERE company_id = ? AND user_id = ?", Integer.class, f.id(), user);
            assertEquals(1, outcomes.stream().filter(o -> o == null).count(), "Exactly one operation wins");
            assertEquals("ACCEPTED".equals(status) ? 1 : 0, membershipsOfUser, status);
            assertTrue(List.of("ACCEPTED", "REVOKED").contains(status));
        }
    }

    @Test
    void everyRoleCanBeInvitedAndAccepted() {
        // Inviting and accepting writes to both tables. A new role missing from the migrations fails here.
        var f = fixture();
        for (CompanyRole role : CompanyRole.values()) {
            if (role == CompanyRole.OWNER) continue;
            String email = role.name().toLowerCase() + "@example.com";
            UUID invitationId = invite(f, email, role);
            UUID user = UUID.randomUUID();
            acceptance.acceptInvitation(new AcceptCompanyInvitationCommand(invitationId, latestToken(invitationId)),
                new CurrentUserIdentity(user, email, true));
            assertEquals(role.name(), jdbc.queryForObject(
                "SELECT role FROM company_memberships WHERE company_id = ? AND user_id = ?", String.class, f.id(), user));
        }
    }

    @Test
    void concurrentDeclineAcceptRevokeAndResendHaveExactlyOneTerminalWinner() throws Exception {
        for (int round = 0; round < 5; round++) {
            var f = fixture();
            String email = "carrera-rechazo" + round + "@example.com";
            UUID invitationId = invite(f, email, CompanyRole.VIEWER);
            String token = latestToken(invitationId);
            var user = new CurrentUserIdentity(UUID.randomUUID(), email, true);

            var acceptOrDecline = race(
                () -> invitationManagement.decline(invitationId, user),
                () -> acceptance.acceptInvitation(new AcceptCompanyInvitationCommand(invitationId, token), user));
            String status = jdbc.queryForObject("SELECT status FROM company_invitations WHERE id = ?", String.class,
                invitationId);
            int memberships = jdbc.queryForObject(
                "SELECT count(*) FROM company_memberships WHERE company_id = ? AND user_id = ?", Integer.class, f.id(),
                user.userId());
            assertEquals(1, acceptOrDecline.stream().filter(o -> o == null).count(), acceptOrDecline.toString());
            assertTrue(List.of("ACCEPTED", "DECLINED").contains(status), status);
            assertEquals("ACCEPTED".equals(status) ? 1 : 0, memberships, "No membership if the rejection won");
            assertEquals(1, closedEvents(invitationId, status), "A single closure event, with the winning reason");

            UUID second = invite(f, "otra-" + email, CompanyRole.VIEWER);
            clock.advance(Duration.ofSeconds(61));
            var revokeOrDecline = race(
                () -> invitationManagement.decline(second, recipient("otra-" + email)),
                () -> invitationManagement.revoke(f.id(), f.owner, second));
            assertEquals(1, revokeOrDecline.stream().filter(o -> o == null).count(), revokeOrDecline.toString());

            UUID third = invite(f, "tercera-" + email, CompanyRole.VIEWER);
            clock.advance(Duration.ofSeconds(61));
            var resendOrDecline = race(
                () -> invitationManagement.decline(third, recipient("tercera-" + email)),
                () -> invitationManagement.resend(f.id(), f.owner, third));
            String thirdStatus = jdbc.queryForObject("SELECT status FROM company_invitations WHERE id = ?",
                String.class, third);
            // Serialized by FOR UPDATE: either it was resent and then declined (both win), or it was declined first
            // and the resend sees the terminal status. In no case is it left PENDING after a committed decline.
            assertEquals("DECLINED", thirdStatus, resendOrDecline.toString());
            assertEquals(1, closedEvents(third, "DECLINED"));
        }
    }

    @Test
    void concurrentTransfersByTheSameOwnerLeaveExactlyOneOwner() throws Exception {
        var f = fixture();
        UUID first = member(f.company, CompanyRole.ADMIN);
        UUID second = member(f.company, CompanyRole.ACCOUNTANT);

        var outcomes = race(
            () -> members.transferOwnership(f.id(), f.owner, first),
            () -> members.transferOwnership(f.id(), f.owner, second));

        assertEquals(1, outcomes.stream().filter(o -> o == null).count());
        assertEquals(1, ownerCount(f.id()));
        assertEquals(1, auditCount(f.id(), "OWNERSHIP_TRANSFERRED"));
        String owner = jdbc.queryForObject("SELECT user_id::text FROM company_memberships WHERE company_id = ? AND role = 'OWNER'",
            String.class, f.id());
        assertEquals(owner, companies.findById(f.id()).orElseThrow().getOwnerId(), "The owner_id projection matches");
    }

    @Test
    void concurrentTransferAndRemovalOfTheSameMemberKeepTheInvariants() throws Exception {
        for (int round = 0; round < 5; round++) {
            var f = fixture();
            UUID admin = member(f.company, CompanyRole.ADMIN);
            UUID target = member(f.company, CompanyRole.CASHIER);

            race(() -> members.transferOwnership(f.id(), f.owner, target),
                () -> members.remove(f.id(), admin, target));

            assertEquals(1, ownerCount(f.id()));
            var targetRow = jdbc.queryForMap("SELECT role, status FROM company_memberships WHERE company_id = ? AND user_id = ?",
                f.id(), target);
            // Either it was transferred (and the removal was denied for being OWNER), or they were removed (and the transfer
            // failed).
            boolean transferred = "OWNER".equals(targetRow.get("role")) && "ACTIVE".equals(targetRow.get("status"));
            boolean removed = "CASHIER".equals(targetRow.get("role")) && "INACTIVE".equals(targetRow.get("status"));
            assertTrue(transferred ^ removed, targetRow.toString());
        }
    }

    @Test
    void concurrentRoleChangesAreSerialized() throws Exception {
        var f = fixture();
        UUID admin = member(f.company, CompanyRole.ADMIN);
        UUID target = member(f.company, CompanyRole.VIEWER);

        var outcomes = race(
            () -> members.updateRole(f.id(), f.owner, target, CompanyRole.BILLER),
            () -> members.updateRole(f.id(), admin, target, CompanyRole.CASHIER));

        assertTrue(outcomes.stream().allMatch(o -> o == null), outcomes.toString());
        String finalRole = jdbc.queryForObject("SELECT role FROM company_memberships WHERE company_id = ? AND user_id = ?",
            String.class, f.id(), target);
        // Serialized by the row's lock: the second change starts from the role the first one left (no loss).
        var changes = auditFromRoles(f.id());
        assertEquals(2, changes.size());
        var first = changes.stream().filter(d -> d.startsWith("fromRole=VIEWER,")).findFirst().orElseThrow();
        String middle = first.substring(first.indexOf("toRole=") + "toRole=".length());
        var second = changes.stream().filter(d -> d != first).findFirst().orElseThrow();
        assertEquals("fromRole=" + middle + ",toRole=" + finalRole, second);
    }

    // --- Utilities ---------------------------------------------------------------------------------------------

    private record Fixture(Company company, UUID owner) {
        Long id() { return company.getId(); }
    }

    private Fixture fixture() {
        UUID owner = UUID.randomUUID();
        return new Fixture(company("DO", owner), owner);
    }

    private Company company(String country, UUID owner) {
        var company = companies.saveAndFlush(new Company("Empresa", "Empresa SRL", "123456789",
            CompanyType.PERSONA_JURIDICA, EconomicActivity.SERVICIOS, "contacto@example.com", country, "Santo Domingo",
            "Santo Domingo Este", "DOP", "Calle principal 1", owner));
        memberships.saveAndFlush(new CompanyMembership(company, owner, CompanyRole.OWNER));
        return company;
    }

    private UUID member(Company company, CompanyRole role) {
        UUID user = UUID.randomUUID();
        memberships.saveAndFlush(new CompanyMembership(company, user, role));
        return user;
    }

    private UUID invite(Fixture f, String email, CompanyRole role) {
        return invitations.createInvitation(new CreateCompanyInvitationCommand(f.id(), email, role),
            new CurrentUserIdentity(f.owner, "owner@example.com", true)).invitationId();
    }

    /** Token of the last delivery event, decrypted as Notification Service would. */
    private String latestToken(UUID invitationId) {
        String payload = jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id = ? "
            + "ORDER BY created_at DESC LIMIT 1", String.class, invitationId.toString());
        return InvitationOutboxTestSupport.decryptAsConsumer(keys, InvitationOutboxTestSupport.readAsConsumer(payload));
    }

    private String hashOf(UUID invitationId) {
        return jdbc.queryForObject("SELECT token_hash FROM company_invitations WHERE id = ?", String.class, invitationId);
    }

    private static CurrentUserIdentity recipient(String email) {
        return new CurrentUserIdentity(UUID.randomUUID(), email, true);
    }

    private int ownerCount(Long companyId) {
        return jdbc.queryForObject("SELECT count(*) FROM company_memberships WHERE company_id = ? AND role = 'OWNER'",
            Integer.class, companyId);
    }

    private MembershipStatus statusOf(Long companyId, UUID userId) {
        return MembershipStatus.valueOf(jdbc.queryForObject(
            "SELECT status FROM company_memberships WHERE company_id = ? AND user_id = ?", String.class, companyId, userId));
    }

    private int auditCount(Long companyId, String action) {
        return action == null
            ? jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE company_id = ? AND action <> 'COMPANY_CREATED' "
                + "AND action <> 'INVITATION_CREATED'", Integer.class, companyId)
            : jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE company_id = ? AND action = ?", Integer.class,
                companyId, action);
    }

    private List<String> auditFromRoles(Long companyId) {
        return jdbc.queryForList("SELECT details FROM audit_events WHERE company_id = ? AND action = 'MEMBER_ROLE_CHANGED'",
            String.class, companyId);
    }

    /** Launches both operations at once; it returns {@code null} for each success or the exception of each failure. */
    private static List<Throwable> race(Callable<?> first, Callable<?> second) throws Exception {
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Throwable>> futures = new ArrayList<>();
            for (Callable<?> call : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        call.call();
                        return null;
                    } catch (ServiceException e) {
                        return e;
                    }
                }));
            }
            start.countDown();
            List<Throwable> outcomes = new ArrayList<>();
            for (var future : futures) {
                outcomes.add(future.get(30, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }

    private static ServiceException assertCode(ErrorCode code, Executable call) {
        var e = assertThrows(ServiceException.class, call);
        assertEquals(code, e.getCode(), e.getMessage());
        return e;
    }
}
