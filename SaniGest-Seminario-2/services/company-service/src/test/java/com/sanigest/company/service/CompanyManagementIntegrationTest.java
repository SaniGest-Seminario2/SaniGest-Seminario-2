package com.sanigest.company.service;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.config.InvitationConfig;
import com.sanigest.company.dtos.command.AcceptCompanyInvitationCommand;
import com.sanigest.company.dtos.command.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.command.UpdateCompanySettingsCommand;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.query.InvitationQuery;
import com.sanigest.company.dtos.query.MemberQuery;
import com.sanigest.company.dtos.query.PageQuery;
import com.sanigest.company.dtos.view.CompanyModuleView;
import com.sanigest.company.dtos.view.CompanySettingsValues;
import com.sanigest.company.dtos.view.MyCompanyView;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.company.enums.type.CompanyModule;
import com.sanigest.company.enums.type.CompanyType;
import com.sanigest.company.enums.type.TaxForm;
import com.sanigest.company.exceptions.InvitationErrors;
import com.sanigest.company.exceptions.InvitationStateException;
import com.sanigest.company.messaging.outbox.InvitationDeliveryOutbox;
import com.sanigest.company.policy.CompanyRoleDelegationPolicy;
import com.sanigest.company.policy.MembershipManagementPolicy;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.security.ConfiguredInvitationEncryptionKeyProvider;
import com.sanigest.company.security.InvitationTokenEncryptionService;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.support.MutableClock;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.outbox.config.OutboxAutoConfiguration;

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
    CompanyModuleService.class, MembershipManagementService.class, InvitationManagementService.class, CompanyQueryService.class, CompanySettingsService.class,
    CompanyInvitationService.class, AcceptInvitationService.class, AuditService.class, InvitationDeliveryOutbox.class,
    CompanyAuthorizationService.class, com.sanigest.company.service.SubscriptionAccessService.class,
    CompanyRoleDelegationPolicy.class, MembershipManagementPolicy.class,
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
    @Autowired private CompanyModuleService modules;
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
        var fixture = fixture();
        var october = java.time.YearMonth.of(2026, 10);
        var november = october.plusMonths(1);
        assertEquals(october, months.get(fixture.id(), fixture.owner).lastClosableMonth());
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> months.close(fixture.id(), fixture.owner, november));

        clock.set(Instant.parse("2026-12-01T05:00:00Z"));
        assertEquals("2026-11-30", months.close(fixture.id(), fixture.owner, november).closedThrough().toString());
        assertCode(ErrorCode.ALREADY_EXISTS, () -> months.close(fixture.id(), fixture.owner, november));
        assertCode(ErrorCode.ALREADY_EXISTS, () -> months.close(fixture.id(), fixture.owner, october));
        assertCode(ErrorCode.ALREADY_EXISTS,
            () -> months.reopen(fixture.id(), fixture.owner, november.plusMonths(1), "Un motivo"));

        var reopened = months.reopen(fixture.id(), fixture.owner, october, "Un motivo");
        assertEquals("2026-09-30", reopened.closedThrough().toString());
        assertEquals(List.of(false, true), reopened.events().stream().map(event -> event.closed()).toList());
        assertEquals("Un motivo", reopened.events().getFirst().reason());
        assertCode(ErrorCode.ALREADY_EXISTS, () -> months.reopen(fixture.id(), fixture.owner, november, "Un motivo"));
        assertEquals(List.of("MONTH_CLOSED closedThrough=2026-11-30", "MONTH_REOPENED closedThrough=2026-09-30"),
            jdbc.queryForList("SELECT action || ' ' || details FROM audit_events WHERE company_id = ? "
                + "AND target_type = 'MONTH' ORDER BY action", String.class, fixture.id()));
    }

    @Test
    void theAccountantClosesButDoesNotReopenAndTheViewerOnlyLooks() {
        var fixture = fixture();
        var month = java.time.YearMonth.of(2026, 1);
        UUID accountant = member(fixture.company, CompanyRole.ACCOUNTANT);
        UUID viewer = member(fixture.company, CompanyRole.VIEWER);
        assertCode(ErrorCode.PERMISSION_DENIED, () -> months.close(fixture.id(), viewer, month));
        months.close(fixture.id(), accountant, month);
        assertEquals("2026-01-31", months.get(fixture.id(), viewer).closedThrough().toString());
        assertCode(ErrorCode.PERMISSION_DENIED, () -> months.reopen(fixture.id(), accountant, month, "Un motivo"));
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> months.get(fixture.id(), member(fixture.company, CompanyRole.CASHIER)));
        months.reopen(fixture.id(), member(fixture.company, CompanyRole.ADMIN), month, "Un motivo");
    }

    // --- Filed returns -------------------------------------------------------------------------------

    @Test
    void aFilingIsMarkedOnceUndoneAndKeptInTheHistory() {
        // In Santo Domingo it is still December 15.
        clock.set(Instant.parse("2026-12-16T03:00:00Z"));
        var fixture = fixture();
        UUID accountant = member(fixture.company, CompanyRole.ACCOUNTANT);
        var november = java.time.YearMonth.of(2026, 11);
        var today = java.time.LocalDate.of(2026, 12, 15);

        assertCode(ErrorCode.INVALID_ARGUMENT,
            () -> filings.mark(fixture.id(), accountant, november.plusMonths(1), TaxForm.F606, today));
        assertCode(ErrorCode.INVALID_ARGUMENT,
            () -> filings.mark(fixture.id(), accountant, november, TaxForm.F606, today.plusDays(1)));
        assertCode(ErrorCode.INVALID_ARGUMENT,
            () -> filings.mark(fixture.id(), accountant, november, TaxForm.F606, november.atEndOfMonth()));

        filings.mark(fixture.id(), accountant, november, TaxForm.F606, today);
        assertCode(ErrorCode.ALREADY_EXISTS,
            () -> filings.mark(fixture.id(), fixture.owner, november, TaxForm.F606, today));
        var both = filings.mark(fixture.id(), fixture.owner, november, TaxForm.IT1, today.minusDays(1));
        assertEquals(List.of(TaxForm.F606, TaxForm.IT1), both.filings().stream().map(event -> event.form()).toList());
        assertEquals(accountant, both.filings().getFirst().actorId());

        var undone = filings.undo(fixture.id(), accountant, november, TaxForm.F606);
        assertCode(ErrorCode.ALREADY_EXISTS, () -> filings.undo(fixture.id(), accountant, november, TaxForm.F606));
        assertEquals(List.of(TaxForm.IT1), undone.filings().stream().map(event -> event.form()).toList());
        assertEquals(3, undone.events().size());
        assertEquals(null, undone.events().getFirst().filedOn());
        assertTrue(filings.get(fixture.id(), fixture.owner, november.minusMonths(1)).events().isEmpty(),
            "Each month, its own");
        // It can be marked again, with another date.
        filings.mark(fixture.id(), accountant, november, TaxForm.F606, today.minusDays(3));
        assertEquals(List.of("TAX_FILED form=606,filedOn=2026-12-12", "TAX_FILED form=606,filedOn=2026-12-15",
                "TAX_FILED form=IT1,filedOn=2026-12-14", "TAX_FILING_UNDONE form=606"),
            jdbc.queryForList("SELECT action || ' ' || details FROM audit_events WHERE company_id = ? "
                + "AND target_type = 'MONTH' ORDER BY action, details", String.class, fixture.id()));
    }

    @Test
    void whoOnlyReadsReportsSeesTheFilingsButDoesNotMarkThem() {
        clock.set(Instant.parse("2026-12-16T03:00:00Z"));
        var fixture = fixture();
        var month = java.time.YearMonth.of(2026, 11);
        var day = java.time.LocalDate.of(2026, 12, 10);
        UUID viewer = member(fixture.company, CompanyRole.VIEWER);
        filings.mark(fixture.id(), fixture.owner, month, TaxForm.F608, day);
        assertEquals(1, filings.get(fixture.id(), viewer, month).filings().size());
        assertCode(ErrorCode.PERMISSION_DENIED, () -> filings.mark(fixture.id(), viewer, month, TaxForm.F606, day));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> filings.undo(fixture.id(), viewer, month, TaxForm.F608));
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> filings.get(fixture.id(), member(fixture.company, CompanyRole.CASHIER), month));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> filings.get(fixture.id(), UUID.randomUUID(), month));
    }

    // --- Modules ------------------------------------------------------------------------------------------------

    @Test
    void aModuleTurnedOffTakesItsPermissionFromEveryoneInThatCompanyUntilItIsTurnedOnAgain() {
        var fixture = fixture();
        var other = fixture();
        UUID cashier = member(fixture.company, CompanyRole.CASHIER);

        modules.update(fixture.id(), fixture.owner, CompanyModule.ASSISTANT, false);
        for (UUID user : List.of(fixture.owner, cashier)) {
            assertFalse(queries.checkPermissions(fixture.id(), user, List.of(CompanyPermission.ASSISTANT_USE)).allowed());
            var mine = queries.getMyPermissions(fixture.id(), user);
            assertFalse(mine.permissions().contains(CompanyPermission.ASSISTANT_USE));
            assertTrue(mine.disabledModules().contains(CompanyModule.ASSISTANT));
        }
        assertTrue(queries.checkPermissions(other.id(), other.owner, List.of(CompanyPermission.ASSISTANT_USE)).allowed(),
            "Each company, its own");
        assertFalse(queries.getMyPermissions(other.id(), other.owner).disabledModules().contains(CompanyModule.ASSISTANT));

        modules.update(fixture.id(), fixture.owner, CompanyModule.ASSISTANT, true);
        assertTrue(queries.checkPermissions(fixture.id(), cashier, List.of(CompanyPermission.ASSISTANT_USE)).allowed());
    }

    @Test
    void switchingAModuleDragsTheRelatedOnesAndIsAuditedOnce() {
        var fixture = fixture();
        assertFalse(enabled(modules.list(fixture.id(), fixture.owner)).contains(CompanyModule.ACCOUNTING));

        var on = enabled(modules.update(fixture.id(), fixture.owner, CompanyModule.BUDGETS, true));
        assertTrue(on.containsAll(List.of(CompanyModule.ACCOUNTING, CompanyModule.BUDGETS)));
        modules.update(fixture.id(), fixture.owner, CompanyModule.BUDGETS, true);
        var off = enabled(modules.update(fixture.id(), fixture.owner, CompanyModule.ACCOUNTING, false));
        assertFalse(off.contains(CompanyModule.ACCOUNTING) || off.contains(CompanyModule.BUDGETS));

        assertEquals(List.of("ACCOUNTING enabled=false", "ACCOUNTING enabled=true", "BUDGETS enabled=false",
                "BUDGETS enabled=true"),
            jdbc.queryForList("SELECT target_id || ' ' || details FROM audit_events WHERE company_id = ? "
                + "AND action = 'COMPANY_MODULE_CHANGED' AND actor_user_id = ? ORDER BY target_id, details", String.class,
                fixture.id(), fixture.owner));
    }

    @Test
    void onlyWhoManagesTheSettingsSwitchesModulesAndTheBasicOnesStayOn() {
        var fixture = fixture();
        UUID accountant = member(fixture.company, CompanyRole.ACCOUNTANT);
        var sales = modules.list(fixture.id(), accountant).stream()
            .filter(view -> view.module() == CompanyModule.SALES).findFirst().orElseThrow();
        assertTrue(sales.enabled() && sales.locked());
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> modules.update(fixture.id(), accountant, CompanyModule.POS, false));
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> modules.list(fixture.id(), member(fixture.company, CompanyRole.CASHIER)));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> modules.update(fixture.id(), fixture().owner, CompanyModule.POS, false));
        assertEquals("module: moduleAlwaysOn", assertCode(ErrorCode.INVALID_ARGUMENT,
            () -> modules.update(fixture.id(), fixture.owner, CompanyModule.SALES, false)).getMessage());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM company_modules WHERE company_id = ?", Integer.class,
            fixture.id()));
    }

    private static List<CompanyModule> enabled(List<CompanyModuleView> views) {
        return views.stream().filter(CompanyModuleView::enabled).map(CompanyModuleView::module).toList();
    }

    // --- Members ------------------------------------------------------------------------------------------------

    @Test
    void ownerChangesRolesSuspendsReactivatesAndRemovesAndEveryChangeIsAudited() {
        var fixture = fixture();
        UUID cashier = member(fixture.company, CompanyRole.CASHIER);

        assertEquals(CompanyRole.BILLER,
            members.updateRole(fixture.id(), fixture.owner, cashier, CompanyRole.BILLER).role());
        clock.advance(Duration.ofSeconds(1));
        assertEquals(MembershipStatus.SUSPENDED, members.suspend(fixture.id(), fixture.owner, cashier).status());
        clock.advance(Duration.ofSeconds(1));
        assertEquals(MembershipStatus.ACTIVE, members.reactivate(fixture.id(), fixture.owner, cashier).status());
        clock.advance(Duration.ofSeconds(1));
        assertEquals(MembershipStatus.INACTIVE, members.remove(fixture.id(), fixture.owner, cashier).status());

        assertEquals(List.of("MEMBER_ROLE_CHANGED", "MEMBER_SUSPENDED", "MEMBER_REACTIVATED", "MEMBER_REMOVED"),
            jdbc.queryForList("SELECT action FROM audit_events WHERE company_id = ? AND target_user_id = ? "
                + "ORDER BY occurred_at", String.class, fixture.id(), cashier));
        var row = jdbc.queryForMap("SELECT * FROM audit_events WHERE company_id = ? AND action = 'MEMBER_ROLE_CHANGED'",
            fixture.id());
        assertEquals(fixture.owner, row.get("actor_user_id"));
        assertEquals("SUCCESS", row.get("outcome"));
        assertEquals("company-service", row.get("actor_service"));
        assertEquals("fromRole=CASHIER,toRole=BILLER", row.get("details"));
    }

    @Test
    void repeatedStatusChangesAreIdempotentAndAuditedOnce() {
        var fixture = fixture();
        UUID viewer = member(fixture.company, CompanyRole.VIEWER);

        members.suspend(fixture.id(), fixture.owner, viewer);
        members.suspend(fixture.id(), fixture.owner, viewer);
        members.remove(fixture.id(), fixture.owner, viewer);
        members.remove(fixture.id(), fixture.owner, viewer);
        members.updateRole(fixture.id(), fixture.owner, member(fixture.company, CompanyRole.CASHIER),
            CompanyRole.CASHIER);

        assertEquals(2, auditCount(fixture.id(), null));
    }

    @Test
    void adminCannotManageAdminsOwnerOrThemselvesAndOperationalRolesCannotManageAnyone() {
        var fixture = fixture();
        UUID admin = member(fixture.company, CompanyRole.ADMIN);
        UUID otherAdmin = member(fixture.company, CompanyRole.ADMIN);
        UUID cashier = member(fixture.company, CompanyRole.CASHIER);
        UUID viewer = member(fixture.company, CompanyRole.VIEWER);

        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.suspend(fixture.id(), admin, otherAdmin));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.suspend(fixture.id(), admin, fixture.owner));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.remove(fixture.id(), admin, admin));
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> members.updateRole(fixture.id(), admin, cashier, CompanyRole.ADMIN));
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> members.updateRole(fixture.id(), viewer, cashier, CompanyRole.VIEWER));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.remove(fixture.id(), cashier, viewer));
        assertCode(ErrorCode.INVALID_ARGUMENT,
            () -> members.updateRole(fixture.id(), fixture.owner, cashier, CompanyRole.OWNER));

        assertEquals(CompanyRole.VIEWER, members.updateRole(fixture.id(), admin, cashier, CompanyRole.VIEWER).role());
        assertEquals(1, auditCount(fixture.id(), null));
        assertEquals(MembershipStatus.ACTIVE, statusOf(fixture.id(), otherAdmin));
    }

    @Test
    void ownerCannotBeSuspendedRemovedOrDemotedAndAlwaysRemainsTheOnlyOwner() {
        var fixture = fixture();

        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.suspend(fixture.id(), fixture.owner, fixture.owner));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.remove(fixture.id(), fixture.owner, fixture.owner));
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> members.updateRole(fixture.id(), fixture.owner, fixture.owner, CompanyRole.ADMIN));

        assertEquals(1, ownerCount(fixture.id()));
        assertEquals(MembershipStatus.ACTIVE, statusOf(fixture.id(), fixture.owner));
    }

    @Test
    void suspendedActorLosesManagementRightsImmediately() {
        var fixture = fixture();
        UUID admin = member(fixture.company, CompanyRole.ADMIN);
        UUID viewer = member(fixture.company, CompanyRole.VIEWER);
        members.suspend(fixture.id(), fixture.owner, admin);

        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.suspend(fixture.id(), admin, viewer));
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> members.list(fixture.id(), admin, new MemberQuery(FIRST_PAGE, null, null)));
        assertFalse(queries.checkPermissions(fixture.id(), admin, List.of(CompanyPermission.MEMBERS_READ)).allowed());
    }

    @Test
    void unknownOrRemovedTargetIsNotFoundButOnlyForAuthorizedActors() {
        var fixture = fixture();
        UUID removed = member(fixture.company, CompanyRole.VIEWER);
        members.remove(fixture.id(), fixture.owner, removed);
        UUID stranger = UUID.randomUUID();

        assertCode(ErrorCode.NOT_FOUND, () -> members.suspend(fixture.id(), fixture.owner, UUID.randomUUID()));
        assertCode(ErrorCode.NOT_FOUND, () -> members.suspend(fixture.id(), fixture.owner, removed));
        // Whoever is not a member gets the generic denial, whether the target exists or not.
        var firstException = assertCode(ErrorCode.PERMISSION_DENIED,
            () -> members.suspend(fixture.id(), stranger, removed));
        var secondException = assertCode(ErrorCode.PERMISSION_DENIED,
            () -> members.suspend(fixture.id(), stranger, UUID.randomUUID()));
        var exception = assertCode(ErrorCode.PERMISSION_DENIED,
            () -> members.suspend(999_999L, stranger, UUID.randomUUID()));
        assertEquals(firstException.getMessage(), secondException.getMessage());
        assertEquals(firstException.getMessage(), exception.getMessage());
    }

    @Test
    void membersAreListedPerCompanyWithPaginationAndFilters() {
        var fixture = fixture();
        var other = fixture();
        for (int i = 0; i < 4; i++) {
            member(fixture.company, CompanyRole.CASHIER);
        }
        UUID removed = member(fixture.company, CompanyRole.VIEWER);
        members.remove(fixture.id(), fixture.owner, removed);
        member(other.company, CompanyRole.CASHIER);

        var page = members.list(fixture.id(), fixture.owner, new MemberQuery(PageQuery.of(0, 2), null, null));
        assertEquals(5, page.totalElements(), "OWNER + 4 cashiers; the removed one does not appear by default");
        assertEquals(3, page.totalPages());
        assertEquals(2, page.items().size());
        assertTrue(page.items().stream().allMatch(membershipView -> membershipView.companyId().equals(fixture.id())));

        var cashiers = members.list(fixture.id(), fixture.owner,
            new MemberQuery(FIRST_PAGE, null, CompanyRole.CASHIER));
        assertEquals(4, cashiers.totalElements());
        var inactive = members.list(fixture.id(), fixture.owner,
            new MemberQuery(FIRST_PAGE, MembershipStatus.INACTIVE, null));
        assertEquals(List.of(removed),
            inactive.items().stream().map(membershipView -> membershipView.userId()).toList());

        assertCode(ErrorCode.INVALID_ARGUMENT, () -> PageQuery.of(0, PageQuery.MAX_SIZE + 1));
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> members.get(other.id(), fixture.owner, other.owner)); // BOLA: another company
    }

    // --- Ownership transfer --------------------------------------------------------------------------------

    @Test
    void transferMakesTheTargetTheOnlyOwnerAndTheFormerOwnerAnAdmin() {
        var fixture = fixture();
        UUID accountant = member(fixture.company, CompanyRole.ACCOUNTANT);

        var result = members.transferOwnership(fixture.id(), fixture.owner, accountant);

        assertEquals(CompanyRole.ADMIN, result.previousOwner().role());
        assertEquals(CompanyRole.OWNER, result.newOwner().role());
        assertEquals(1, ownerCount(fixture.id()));
        assertEquals(accountant.toString(), companies.findById(fixture.id()).orElseThrow().getOwnerId());
        assertEquals(1, auditCount(fixture.id(), "OWNERSHIP_TRANSFERRED"));
        // The former OWNER can no longer transfer or delete the company.
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> members.transferOwnership(fixture.id(), fixture.owner, accountant));
        assertFalse(queries.checkPermissions(fixture.id(), fixture.owner,
            List.of(CompanyPermission.COMPANY_OWNERSHIP_TRANSFER)).allowed());
    }

    @Test
    void transferPreconditions() {
        var fixture = fixture();
        UUID admin = member(fixture.company, CompanyRole.ADMIN);
        UUID suspended = member(fixture.company, CompanyRole.VIEWER);
        members.suspend(fixture.id(), fixture.owner, suspended);

        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.transferOwnership(fixture.id(), admin, admin));
        assertCode(ErrorCode.INVALID_ARGUMENT,
            () -> members.transferOwnership(fixture.id(), fixture.owner, fixture.owner));
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> members.transferOwnership(fixture.id(), fixture.owner, suspended));
        assertCode(ErrorCode.NOT_FOUND,
            () -> members.transferOwnership(fixture.id(), fixture.owner, UUID.randomUUID()));
        assertEquals(1, ownerCount(fixture.id()));
        assertEquals(0, auditCount(fixture.id(), "OWNERSHIP_TRANSFERRED"));
    }

    @Test
    void databaseRejectsASecondOwnerOrASuspendedOwner() {
        var fixture = fixture();
        UUID admin = member(fixture.company, CompanyRole.ADMIN);

        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
            "UPDATE company_memberships SET role = 'OWNER' WHERE company_id = ? AND user_id = ?", fixture.id(), admin));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
            "UPDATE company_memberships SET status = 'SUSPENDED' WHERE company_id = ? AND user_id = ?", fixture.id(),
            fixture.owner));
        assertEquals(1, ownerCount(fixture.id()));
    }

    // --- Invitations: revocation and resend ---------------------------------------------------------------------

    @Test
    void revokeIsIdempotentAuditedOnceAndTheLinkStopsWorking() {
        var fixture = fixture();
        UUID invitationId = invite(fixture, "revocar@example.com", CompanyRole.CASHIER);
        String token = latestToken(invitationId);

        assertEquals(InvitationStatus.REVOKED,
            invitationManagement.revoke(fixture.id(), fixture.owner, invitationId).status());
        assertEquals(InvitationStatus.REVOKED,
            invitationManagement.revoke(fixture.id(), fixture.owner, invitationId).status());

        assertEquals(1, auditCount(fixture.id(), "INVITATION_REVOKED"));
        assertThrows(InvitationStateException.class, () -> acceptance.acceptInvitation(
            new AcceptCompanyInvitationCommand(invitationId, token), recipient("revocar@example.com")));
        assertCode(ErrorCode.INVALID_ARGUMENT,
            () -> invitationManagement.resend(fixture.id(), fixture.owner, invitationId));
    }

    // --- Invitations: declined by the recipient ---------------------------------------------------------------

    @Test
    void recipientDeclinesWithoutMembershipAndTheInvitationCannotBeAcceptedRevokedOrResentAfterwards() {
        var fixture = fixture();
        UUID invitationId = invite(fixture, "rechaza@example.com", CompanyRole.CASHIER);
        String token = latestToken(invitationId);
        var recipient = recipient("Rechaza@Example.com");

        var declined = invitationManagement.decline(invitationId, recipient);
        var replay = invitationManagement.decline(invitationId, recipient);

        assertEquals(InvitationStatus.DECLINED, declined.status());
        assertFalse(declined.replayed());
        assertTrue(replay.replayed(), "Repeating the rejection neither writes nor audits");
        assertEquals(declined.declinedAt(), replay.declinedAt());
        assertEquals(1, auditCount(fixture.id(), "INVITATION_DECLINED"));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM company_memberships WHERE company_id = ? AND user_id = ?",
            Integer.class, fixture.id(), recipient.userId()));
        var row = jdbc.queryForMap("SELECT status, declined_by, declined_at FROM company_invitations WHERE id = ?",
            invitationId);
        assertEquals("DECLINED", row.get("status"));
        assertEquals(recipient.userId(), row.get("declined_by"));
        assertNotNull(row.get("declined_at"));

        var stateError = assertThrows(InvitationStateException.class, () -> acceptance.acceptInvitation(
            new AcceptCompanyInvitationCommand(invitationId, token), recipient));
        assertEquals(InvitationStateException.Reason.DECLINED, stateError.getReason());
        assertCode(ErrorCode.INVALID_ARGUMENT,
            () -> invitationManagement.revoke(fixture.id(), fixture.owner, invitationId));
        clock.advance(Duration.ofSeconds(61));
        assertCode(ErrorCode.INVALID_ARGUMENT,
            () -> invitationManagement.resend(fixture.id(), fixture.owner, invitationId));
        assertEquals(InvitationStatus.DECLINED,
            invitationManagement.get(fixture.id(), fixture.owner, invitationId).status(),
            "The administrator sees the rejection");
        // Inviting again creates a new invitation (the unique index only counts PENDING).
        assertNotEquals(invitationId, invite(fixture, "rechaza@example.com", CompanyRole.CASHIER));
    }

    @Test
    void onlyTheCurrentVerifiedRecipientCanDeclineAndTheErrorRevealsNothing() {
        var fixture = fixture();
        UUID invitationId = invite(fixture, "destinatario@example.com", CompanyRole.VIEWER);

        var other = assertCode(ErrorCode.PERMISSION_DENIED,
            () -> invitationManagement.decline(invitationId, recipient("otro@example.com")));
        var missing = assertCode(ErrorCode.PERMISSION_DENIED,
            () -> invitationManagement.decline(UUID.randomUUID(), recipient("destinatario@example.com")));
        assertEquals(other.getMessage(), missing.getMessage(), "Same message: it does not reveal whether the invitation exists");
        assertCode(ErrorCode.PERMISSION_DENIED, () -> invitationManagement.decline(invitationId,
            new CurrentUserIdentity(UUID.randomUUID(), "destinatario@example.com", false)));

        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM company_invitations WHERE id = ?", String.class,
            invitationId));
        assertEquals(0, auditCount(fixture.id(), "INVITATION_DECLINED"));
    }

    @Test
    void declineRespectsExpirationAndTerminalStates() {
        var fixture = fixture();
        UUID expired = invite(fixture, "tarde@example.com", CompanyRole.VIEWER);
        UUID accepted = invite(fixture, "acepto@example.com", CompanyRole.VIEWER);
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
            Integer.class, fixture.id(), acceptor.userId()), "Declining does not touch an already created membership");
    }

    @Test
    void theDeclinedStateIsGuardedByTheDatabase() {
        var fixture = fixture();
        UUID invitationId = invite(fixture, "check@example.com", CompanyRole.VIEWER);

        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
            "UPDATE company_invitations SET status = 'DECLINED' WHERE id = ?", invitationId),
            "DECLINED requires declined_by and declined_at");
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
            "UPDATE company_invitations SET status = 'ARCHIVED' WHERE id = ?", invitationId),
            "Only the known statuses are allowed");
    }

    @Test
    void resendRotatesTheTokenAppendsANewDeliveryEventAndInvalidatesTheOldLink() {
        var fixture = fixture();
        UUID invitationId = invite(fixture, "reenviar@example.com", CompanyRole.VIEWER);
        String oldToken = latestToken(invitationId);
        String oldHash = hashOf(invitationId);

        clock.advance(Duration.ofSeconds(61));
        var view = invitationManagement.resend(fixture.id(), fixture.owner, invitationId);

        assertEquals(1, view.resendCount());
        assertNotEquals(oldHash, hashOf(invitationId));
        assertEquals(2, jdbc.queryForObject("SELECT count(DISTINCT id) FROM outbox_events WHERE aggregate_id = ?",
            Integer.class, invitationId.toString()), "A new event with another eventId; the contract stays at v1");
        String newToken = latestToken(invitationId);
        assertNotEquals(oldToken, newToken);
        assertEquals(1, auditCount(fixture.id(), "INVITATION_RESENT"));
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
        var fixture = fixture();
        UUID revoked = invite(fixture, "cierre-revocada@example.com", CompanyRole.CASHIER);
        UUID declined = invite(fixture, "cierre-rechazada@example.com", CompanyRole.CASHIER);
        UUID accepted = invite(fixture, "cierre-aceptada@example.com", CompanyRole.CASHIER);

        invitationManagement.revoke(fixture.id(), fixture.owner, revoked);
        invitationManagement.revoke(fixture.id(), fixture.owner, revoked);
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
        var fixture = fixture();
        UUID invitationId = invite(fixture, "vigencia@example.com", CompanyRole.VIEWER);
        clock.advance(Duration.ofSeconds(61));
        invitationManagement.resend(fixture.id(), fixture.owner, invitationId);
        clock.advance(Duration.ofSeconds(61));
        invitationManagement.resend(fixture.id(), fixture.owner, invitationId);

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
        var fixture = fixture();
        UUID invitationId = invite(fixture, "limite@example.com", CompanyRole.VIEWER);

        assertCode(ErrorCode.RESOURCE_EXHAUSTED,
            () -> invitationManagement.resend(fixture.id(), fixture.owner, invitationId));
        clock.advance(Duration.ofSeconds(61));
        invitationManagement.resend(fixture.id(), fixture.owner, invitationId);
        assertCode(ErrorCode.RESOURCE_EXHAUSTED,
            () -> invitationManagement.resend(fixture.id(), fixture.owner, invitationId));
        clock.advance(Duration.ofSeconds(61));
        invitationManagement.resend(fixture.id(), fixture.owner, invitationId);
        clock.advance(Duration.ofSeconds(61));
        var exception = assertCode(ErrorCode.RESOURCE_EXHAUSTED,
            () -> invitationManagement.resend(fixture.id(), fixture.owner, invitationId));
        assertEquals(InvitationErrors.MAX_RESENDS, exception.getMessage());

        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE aggregate_id = ?", Integer.class,
            invitationId.toString()), "Creation + 2 resends; the rejected ones generate no email");
    }

    @Test
    void expiredInvitationIsReportedAsExpiredAndCannotBeResent() {
        var fixture = fixture();
        UUID invitationId = invite(fixture, "vencida@example.com", CompanyRole.VIEWER);
        clock.advance(Duration.ofHours(49));

        assertEquals(InvitationStatus.EXPIRED,
            invitationManagement.get(fixture.id(), fixture.owner, invitationId).status());
        assertCode(ErrorCode.INVALID_ARGUMENT,
            () -> invitationManagement.resend(fixture.id(), fixture.owner, invitationId));
        assertCode(ErrorCode.INVALID_ARGUMENT,
            () -> invitationManagement.revoke(fixture.id(), fixture.owner, invitationId));
        var expired = invitationManagement.list(fixture.id(), fixture.owner,
            new InvitationQuery(FIRST_PAGE, InvitationStatus.EXPIRED, null, null, null));
        assertEquals(List.of(invitationId),
            expired.items().stream().map(invitationView -> invitationView.invitationId()).toList());
    }

    @Test
    void adminCannotRevokeOrResendAnAdminInvitationCreatedByTheOwner() {
        var fixture = fixture();
        UUID admin = member(fixture.company, CompanyRole.ADMIN);
        UUID invitationId = invite(fixture, "nuevo-admin@example.com", CompanyRole.ADMIN);
        clock.advance(Duration.ofSeconds(61));

        assertCode(ErrorCode.PERMISSION_DENIED, () -> invitationManagement.revoke(fixture.id(), admin, invitationId));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> invitationManagement.resend(fixture.id(), admin, invitationId));
        assertEquals(InvitationStatus.PENDING, invitationManagement.get(fixture.id(), admin, invitationId).status());
    }

    @Test
    void invitationsAreScopedToTheirCompany() {
        var fixture = fixture();
        var other = fixture();
        UUID foreign = invite(other, "ajena@example.com", CompanyRole.VIEWER);

        // f.owner is OWNER in their company, but the invitation belongs to another one: it does not exist in this scope.
        assertCode(ErrorCode.NOT_FOUND, () -> invitationManagement.get(fixture.id(), fixture.owner, foreign));
        assertCode(ErrorCode.NOT_FOUND, () -> invitationManagement.revoke(fixture.id(), fixture.owner, foreign));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> invitationManagement.get(other.id(), fixture.owner, foreign));
        assertEquals(0, invitationManagement.list(fixture.id(), fixture.owner,
            new InvitationQuery(FIRST_PAGE, null, null, "ajena@example.com", null)).totalElements());
    }

    @Test
    void recipientSeesOnlyPendingCurrentInvitationsForTheirVerifiedEmail() {
        var firstFixture = fixture();
        var secondFixture = fixture();
        invite(firstFixture, "persona@example.com", CompanyRole.VIEWER);
        invite(secondFixture, "persona@example.com", CompanyRole.CASHIER);
        UUID revoked = invite(secondFixture, "otra@example.com", CompanyRole.VIEWER);
        invitationManagement.revoke(secondFixture.id(), secondFixture.owner, revoked);

        var mine = invitationManagement.listForRecipient(recipient("  Persona@Example.com "));
        assertEquals(2, mine.size());
        assertCode(ErrorCode.PERMISSION_DENIED, () -> invitationManagement.listForRecipient(
            new CurrentUserIdentity(UUID.randomUUID(), "persona@example.com", false)));
    }

    // --- Queries -----------------------------------------------------------------------------------------------

    @Test
    void myCompaniesMembershipAndPermissions() {
        var fixture = fixture();
        var otherFixture = fixture();
        UUID user = member(fixture.company, CompanyRole.CASHIER);
        memberships.saveAndFlush(new CompanyMembership(otherFixture.company, user, CompanyRole.VIEWER));
        members.suspend(otherFixture.id(), otherFixture.owner, user);

        var mine = queries.listMyCompanies(user);
        assertEquals(2, mine.size(), "The suspended ones are shown to explain the access");
        assertEquals(MembershipStatus.SUSPENDED, queries.getMyMembership(otherFixture.id(), user).status());
        assertCode(ErrorCode.PERMISSION_DENIED, () -> queries.getMyPermissions(otherFixture.id(), user));

        var permissions = queries.getMyPermissions(fixture.id(), user);
        assertEquals(CompanyRole.CASHIER, permissions.role());
        assertFalse(permissions.permissions().contains(CompanyPermission.MEMBERS_UPDATE_ROLE));

        var check = queries.checkPermissions(fixture.id(), user,
            List.of(CompanyPermission.COMPANY_READ, CompanyPermission.MEMBERS_REMOVE));
        assertFalse(check.allowed());
        assertTrue(check.decisions().get(CompanyPermission.COMPANY_READ));
        assertFalse(check.decisions().get(CompanyPermission.MEMBERS_REMOVE));

        members.remove(fixture.id(), fixture.owner, user);
        assertEquals(1, queries.listMyCompanies(user).size());
        assertCode(ErrorCode.PERMISSION_DENIED, () -> queries.getMyMembership(fixture.id(), user));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> queries.getCompany(fixture.id(), user));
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
        var fixture = fixture();
        UUID user = UUID.randomUUID();
        memberships.saveAndFlush(new CompanyMembership(fixture.company, user, CompanyRole.ADMIN));
        members.remove(fixture.id(), fixture.owner, user);

        UUID invitationId = invite(fixture, "vuelve@example.com", CompanyRole.VIEWER);
        var accepted = acceptance.acceptInvitation(new AcceptCompanyInvitationCommand(invitationId, latestToken(invitationId)),
            new CurrentUserIdentity(user, "vuelve@example.com", true));

        assertEquals(CompanyRole.VIEWER, accepted.role(), "They come back with the invitation's role, not the previous one");
        assertEquals(MembershipStatus.ACTIVE, statusOf(fixture.id(), user));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM company_memberships WHERE company_id = ? AND user_id = ?",
            Integer.class, fixture.id(), user));
        assertEquals(1, auditCount(fixture.id(), "MEMBER_REJOINED"));
    }

    // --- Auditing ----------------------------------------------------------------------------------------------

    @Test
    void auditTrailIsAppendOnly() {
        var fixture = fixture();
        members.suspend(fixture.id(), fixture.owner, member(fixture.company, CompanyRole.VIEWER));
        assertTrue(auditCount(fixture.id(), null) >= 1);

        assertThrows(DataAccessException.class, () -> jdbc.update("UPDATE audit_events SET details = 'x'"));
        assertThrows(DataAccessException.class, () -> jdbc.update("DELETE FROM audit_events"));
        assertThrows(DataAccessException.class, () -> jdbc.execute("TRUNCATE audit_events"));
        assertTrue(auditCount(fixture.id(), null) >= 1);
    }

    @Test
    void auditIsWrittenInTheSameTransactionSoADeniedOperationLeavesNoTrace() {
        var fixture = fixture();
        UUID viewer = member(fixture.company, CompanyRole.VIEWER);
        UUID cashier = member(fixture.company, CompanyRole.CASHIER);

        assertCode(ErrorCode.PERMISSION_DENIED, () -> members.suspend(fixture.id(), viewer, cashier));
        assertEquals(0, auditCount(fixture.id(), null));
    }

    // --- Concurrency ------------------------------------------------------------------------------------------

    @Test
    void concurrentRevokeAndAcceptHaveExactlyOneWinner() throws Exception {
        for (int round = 0; round < 5; round++) {
            var fixture = fixture();
            String email = "carrera" + round + "@example.com";
            UUID invitationId = invite(fixture, email, CompanyRole.VIEWER);
            String token = latestToken(invitationId);
            UUID user = UUID.randomUUID();

            var outcomes = race(
                () -> invitationManagement.revoke(fixture.id(), fixture.owner, invitationId),
                () -> acceptance.acceptInvitation(new AcceptCompanyInvitationCommand(invitationId, token),
                    new CurrentUserIdentity(user, email, true)));

            String status = jdbc.queryForObject("SELECT status FROM company_invitations WHERE id = ?", String.class,
                invitationId);
            int membershipsOfUser = jdbc.queryForObject(
                "SELECT count(*) FROM company_memberships WHERE company_id = ? AND user_id = ?", Integer.class,
                fixture.id(), user);
            assertEquals(1, outcomes.stream().filter(throwable -> throwable == null).count(),
                "Exactly one operation wins");
            assertEquals("ACCEPTED".equals(status) ? 1 : 0, membershipsOfUser, status);
            assertTrue(List.of("ACCEPTED", "REVOKED").contains(status));
        }
    }

    @Test
    void everyRoleCanBeInvitedAndAccepted() {
        // Inviting and accepting writes to both tables. A new role missing from the migrations fails here.
        var fixture = fixture();
        for (CompanyRole role : CompanyRole.values()) {
            if (role == CompanyRole.OWNER) continue;
            String email = role.name().toLowerCase() + "@example.com";
            UUID invitationId = invite(fixture, email, role);
            UUID user = UUID.randomUUID();
            acceptance.acceptInvitation(new AcceptCompanyInvitationCommand(invitationId, latestToken(invitationId)),
                new CurrentUserIdentity(user, email, true));
            assertEquals(role.name(), jdbc.queryForObject(
                "SELECT role FROM company_memberships WHERE company_id = ? AND user_id = ?", String.class, fixture.id(),
                user));
        }
    }

    @Test
    void concurrentDeclineAcceptRevokeAndResendHaveExactlyOneTerminalWinner() throws Exception {
        for (int round = 0; round < 5; round++) {
            var fixture = fixture();
            String email = "carrera-rechazo" + round + "@example.com";
            UUID invitationId = invite(fixture, email, CompanyRole.VIEWER);
            String token = latestToken(invitationId);
            var user = new CurrentUserIdentity(UUID.randomUUID(), email, true);

            var acceptOrDecline = race(
                () -> invitationManagement.decline(invitationId, user),
                () -> acceptance.acceptInvitation(new AcceptCompanyInvitationCommand(invitationId, token), user));
            String status = jdbc.queryForObject("SELECT status FROM company_invitations WHERE id = ?", String.class,
                invitationId);
            int memberships = jdbc.queryForObject(
                "SELECT count(*) FROM company_memberships WHERE company_id = ? AND user_id = ?", Integer.class,
                fixture.id(),
                user.userId());
            assertEquals(1, acceptOrDecline.stream().filter(throwable -> throwable == null).count(),
                acceptOrDecline.toString());
            assertTrue(List.of("ACCEPTED", "DECLINED").contains(status), status);
            assertEquals("ACCEPTED".equals(status) ? 1 : 0, memberships, "No membership if the rejection won");
            assertEquals(1, closedEvents(invitationId, status), "A single closure event, with the winning reason");

            UUID second = invite(fixture, "otra-" + email, CompanyRole.VIEWER);
            clock.advance(Duration.ofSeconds(61));
            var revokeOrDecline = race(
                () -> invitationManagement.decline(second, recipient("otra-" + email)),
                () -> invitationManagement.revoke(fixture.id(), fixture.owner, second));
            assertEquals(1, revokeOrDecline.stream().filter(throwable -> throwable == null).count(),
                revokeOrDecline.toString());

            UUID third = invite(fixture, "tercera-" + email, CompanyRole.VIEWER);
            clock.advance(Duration.ofSeconds(61));
            var resendOrDecline = race(
                () -> invitationManagement.decline(third, recipient("tercera-" + email)),
                () -> invitationManagement.resend(fixture.id(), fixture.owner, third));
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
        var fixture = fixture();
        UUID first = member(fixture.company, CompanyRole.ADMIN);
        UUID second = member(fixture.company, CompanyRole.ACCOUNTANT);

        var outcomes = race(
            () -> members.transferOwnership(fixture.id(), fixture.owner, first),
            () -> members.transferOwnership(fixture.id(), fixture.owner, second));

        assertEquals(1, outcomes.stream().filter(throwable -> throwable == null).count());
        assertEquals(1, ownerCount(fixture.id()));
        assertEquals(1, auditCount(fixture.id(), "OWNERSHIP_TRANSFERRED"));
        String owner = jdbc.queryForObject("SELECT user_id::text FROM company_memberships WHERE company_id = ? AND role = 'OWNER'",
            String.class, fixture.id());
        assertEquals(owner, companies.findById(fixture.id()).orElseThrow().getOwnerId(),
            "The owner_id projection matches");
    }

    @Test
    void concurrentTransferAndRemovalOfTheSameMemberKeepTheInvariants() throws Exception {
        for (int round = 0; round < 5; round++) {
            var fixture = fixture();
            UUID admin = member(fixture.company, CompanyRole.ADMIN);
            UUID target = member(fixture.company, CompanyRole.CASHIER);

            race(() -> members.transferOwnership(fixture.id(), fixture.owner, target),
                () -> members.remove(fixture.id(), admin, target));

            assertEquals(1, ownerCount(fixture.id()));
            var targetRow = jdbc.queryForMap("SELECT role, status FROM company_memberships WHERE company_id = ? AND user_id = ?",
                fixture.id(), target);
            // Either it was transferred (and the removal was denied for being OWNER), or they were removed (and the transfer
            // failed).
            boolean transferred = "OWNER".equals(targetRow.get("role")) && "ACTIVE".equals(targetRow.get("status"));
            boolean removed = "CASHIER".equals(targetRow.get("role")) && "INACTIVE".equals(targetRow.get("status"));
            assertTrue(transferred ^ removed, targetRow.toString());
        }
    }

    @Test
    void concurrentRoleChangesAreSerialized() throws Exception {
        var fixture = fixture();
        UUID admin = member(fixture.company, CompanyRole.ADMIN);
        UUID target = member(fixture.company, CompanyRole.VIEWER);

        var outcomes = race(
            () -> members.updateRole(fixture.id(), fixture.owner, target, CompanyRole.BILLER),
            () -> members.updateRole(fixture.id(), admin, target, CompanyRole.CASHIER));

        assertTrue(outcomes.stream().allMatch(throwable -> throwable == null), outcomes.toString());
        String finalRole = jdbc.queryForObject("SELECT role FROM company_memberships WHERE company_id = ? AND user_id = ?",
            String.class, fixture.id(), target);
        // Serialized by the row's lock: the second change starts from the role the first one left (no loss).
        var changes = auditFromRoles(fixture.id());
        assertEquals(2, changes.size());
        var first = changes.stream().filter(change -> change.startsWith("fromRole=VIEWER,")).findFirst().orElseThrow();
        String middle = first.substring(first.indexOf("toRole=") + "toRole=".length());
        var second = changes.stream().filter(change -> change != first).findFirst().orElseThrow();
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

    private UUID invite(Fixture fixture, String email, CompanyRole role) {
        return invitations.createInvitation(new CreateCompanyInvitationCommand(fixture.id(), email, role),
            new CurrentUserIdentity(fixture.owner, "owner@example.com", true)).invitationId();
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
                    } catch (ServiceException exception) {
                        return exception;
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
        var exception = assertThrows(ServiceException.class, call);
        assertEquals(code, exception.getCode(), exception.getMessage());
        return exception;
    }
}
