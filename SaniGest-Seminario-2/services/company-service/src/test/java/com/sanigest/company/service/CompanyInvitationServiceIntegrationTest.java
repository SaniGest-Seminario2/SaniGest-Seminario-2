package com.sanigest.company.service;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.config.ClockConfig;
import com.sanigest.company.config.InvitationConfig;
import com.sanigest.company.dtos.command.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.view.CreatedCompanyInvitation;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.enums.type.CompanyType;
import com.sanigest.company.exceptions.InvitationErrors;
import com.sanigest.company.policy.CompanyRoleDelegationPolicy;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.security.ConfiguredInvitationEncryptionKeyProvider;
import com.sanigest.company.security.InvitationTokenEncryptionService;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.outbox.config.OutboxAutoConfiguration;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Creation of invitations against a real PostgreSQL, with the partial index and the constraints of the SQL
 * script.
 * Without @DataJpaTest's test transaction: each call to the service opens and commits its own transaction.
 */
@Testcontainers
@DataJpaTest(properties = {
    InvitationOutboxTestSupport.TEST_KEY_PROPERTY,
    InvitationOutboxTestSupport.TEST_KEY_ID_PROPERTY
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(OutboxAutoConfiguration.class)
@Import({
    CompanyInvitationService.class, com.sanigest.company.service.AuditService.class,
        com.sanigest.company.messaging.outbox.InvitationDeliveryOutbox.class, CompanyAuthorizationService.class,
        com.sanigest.company.service.SubscriptionAccessService.class, CompanyRoleDelegationPolicy.class,
    InvitationTokenGenerator.class, InvitationConfig.class, ClockConfig.class,
    ConfiguredInvitationEncryptionKeyProvider.class, InvitationTokenEncryptionService.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class CompanyInvitationServiceIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    @Autowired private CompanyInvitationService service;
    @Autowired private CompanyRepository companies;
    @Autowired private CompanyMembershipRepository memberships;
    @Autowired private CompanyInvitationRepository invitations;
    @Autowired private InvitationTokenGenerator tokens;
    @Autowired private ConfiguredInvitationEncryptionKeyProvider keys;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;

    // --- TC-01 ---

    @Test
    void tc01_ownerCreatesPendingInvitation() {
        var actor = actor();
        var company = companyWith(actor, CompanyRole.OWNER);
        Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);

        var result = service.createInvitation(command(company, "  Nuevo.Usuario@Example.COM", CompanyRole.ACCOUNTANT), actor);

        var row = jdbc.queryForMap("SELECT * FROM company_invitations WHERE id = ?", result.invitationId());
        assertEquals("PENDING", row.get("status"));
        assertEquals(company.getId(), ((Number) row.get("company_id")).longValue());
        assertEquals("ACCOUNTANT", row.get("role"));
        assertEquals("nuevo.usuario@example.com", row.get("email"));
        assertEquals(actor.userId(), row.get("invited_by"));
        assertTrue(InvitationTokenGenerator.isValidHash((String) row.get("token_hash")));

        var stored = invitations.findById(result.invitationId()).orElseThrow();
        assertFalse(stored.getCreatedAt().isBefore(before));
        assertEquals(stored.getCreatedAt().plus(Duration.ofHours(48)), stored.getExpiresAt());
        assertEquals(stored.getExpiresAt(), result.expiresAt());
    }

    // --- TC-02 ---

    @Test
    void tc02_authorizationIsEvaluatedPerCompany() {
        var actor = actor();
        var ownedCompany = companyWith(actor, CompanyRole.OWNER);
        var cashierCompany = companyWith(actor, CompanyRole.CASHIER);
        var foreignCompany = companyWith(actor(), CompanyRole.OWNER);

        assertNotNull(service.createInvitation(command(ownedCompany, "a@example.com", CompanyRole.VIEWER), actor));

        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> service.createInvitation(command(cashierCompany, "a@example.com", CompanyRole.VIEWER), actor));
        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> service.createInvitation(command(foreignCompany, "a@example.com", CompanyRole.VIEWER), actor));
        assertEquals(0, invitationCount(cashierCompany));
        assertEquals(0, invitationCount(foreignCompany));
    }

    @Test
    void adminCannotInviteAdminButOwnerCan() {
        var owner = actor();
        var admin = actor();
        var company = companyWith(owner, CompanyRole.OWNER);
        memberships.saveAndFlush(new CompanyMembership(company, admin.userId(), CompanyRole.ADMIN));

        assertCode(ErrorCode.PERMISSION_DENIED,
            () -> service.createInvitation(command(company, "jefe@example.com", CompanyRole.ADMIN), admin));
        assertCode(ErrorCode.INVALID_ARGUMENT,
            () -> service.createInvitation(command(company, "jefe@example.com", CompanyRole.OWNER), owner));
        assertEquals(CompanyRole.ADMIN,
            service.createInvitation(command(company, "jefe@example.com", CompanyRole.ADMIN), owner).role());
    }

    // --- TC-03 ---

    @Test
    void tc03_rejectsDuplicateCurrentPendingInvitationAndKeepsTheOriginal() {
        var actor = actor();
        var company = companyWith(actor, CompanyRole.OWNER);
        var first = service.createInvitation(command(company, "dup@example.com", CompanyRole.VIEWER), actor);
        var original = invitations.findById(first.invitationId()).orElseThrow();

        assertCode(ErrorCode.ALREADY_EXISTS,
            () -> service.createInvitation(command(company, "DUP@example.com ", CompanyRole.BILLER), actor));

        var after = invitations.findById(original.getId()).orElseThrow();
        assertEquals(InvitationStatus.PENDING, after.getStatus());
        assertEquals(original.getTokenHash(), after.getTokenHash());
        assertEquals(original.getExpiresAt(), after.getExpiresAt());
        assertEquals(CompanyRole.VIEWER, after.getRole());
        assertEquals(original.getVersion(), after.getVersion());
        assertEquals(1, invitationCount(company));
    }

    // --- TC-04 ---

    @Test
    void tc04_expiresOverdueInvitationAndCreatesNewOne() {
        var actor = actor();
        var company = companyWith(actor, CompanyRole.OWNER);
        var overdue = overduePending(company, "vencida@example.com", actor);

        var result = service.createInvitation(command(company, "vencida@example.com", CompanyRole.VIEWER), actor);

        var previous = invitations.findById(overdue.getId()).orElseThrow();
        var renewed = invitations.findById(result.invitationId()).orElseThrow();
        assertEquals(InvitationStatus.EXPIRED, previous.getStatus());
        assertEquals(InvitationStatus.PENDING, renewed.getStatus());
        assertNotEquals(previous.getTokenHash(), renewed.getTokenHash());
        assertEquals(2, invitationCount(company));
    }

    // --- TC-05 ---

    @Test
    void tc05_failureAfterExpiringRollsBackTheExpiration() {
        var actor = actor();
        var company = companyWith(actor, CompanyRole.OWNER);
        var overdue = overduePending(company, "falla@example.com", actor);

        jdbc.execute("""
            CREATE OR REPLACE FUNCTION reject_invitation() RETURNS trigger AS $$
            BEGIN
                IF NEW.email = 'falla@example.com' THEN
                    RAISE EXCEPTION 'invitation insert rejected by test';
                END IF;
                RETURN NEW;
            END $$ LANGUAGE plpgsql""");
        jdbc.execute("CREATE TRIGGER reject_invitation BEFORE INSERT ON company_invitations FOR EACH ROW EXECUTE FUNCTION reject_invitation()");
        try {
            assertThrows(RuntimeException.class,
                () -> service.createInvitation(command(company, "falla@example.com", CompanyRole.VIEWER), actor));
        } finally {
            jdbc.execute("DROP TRIGGER reject_invitation ON company_invitations");
            jdbc.execute("DROP FUNCTION reject_invitation()");
        }

        // Checked from another transaction: neither the new invitation nor the expiry was committed.
        assertEquals(1, invitationCount(company));
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM company_invitations WHERE id = ?", String.class, overdue.getId()));
        assertEquals(0L, jdbc.queryForObject("SELECT version FROM company_invitations WHERE id = ?", Long.class, overdue.getId()));
    }

    // --- TC-06 ---

    @Test
    void tc06_concurrentCreationsAllowAtMostOne() throws Exception {
        var actor = actor();
        var company = companyWith(actor, CompanyRole.OWNER);
        var history = service.createInvitation(command(company, "carrera@example.com", CompanyRole.VIEWER), actor);
        revoke(history);

        var conflict = race(company, "carrera@example.com", actor);

        assertEquals(ErrorCode.ALREADY_EXISTS, conflict.getCode());
        assertEquals(InvitationErrors.PENDING_EXISTS, conflict.getMessage());
        assertEquals(1, pendingCount(company, "carrera@example.com"));
        assertEquals(2, invitationCount(company), "The history is kept (REVOKED) and a single PENDING");
    }

    @Test
    void tc06b_concurrentExpirationOfTheSameOverdueInvitationAllowsAtMostOne() throws Exception {
        var actor = actor();
        var company = companyWith(actor, CompanyRole.OWNER);
        var overdue = overduePending(company, "vencida-carrera@example.com", actor);

        var conflict = race(company, "vencida-carrera@example.com", actor);

        assertEquals(ErrorCode.ALREADY_EXISTS, conflict.getCode());
        assertEquals(InvitationErrors.CONCURRENT_CHANGE, conflict.getMessage());
        assertEquals(1, pendingCount(company, "vencida-carrera@example.com"));
        assertEquals("EXPIRED", jdbc.queryForObject("SELECT status FROM company_invitations WHERE id = ?", String.class, overdue.getId()));
        assertEquals(2, invitationCount(company));
    }

    // --- TC-07 ---

    @Test
    void tc07_unregisteredRecipientGetsInvitationWithoutMembershipsOrProfiles() {
        var actor = actor();
        var company = companyWith(actor, CompanyRole.OWNER);
        int membershipsBefore = jdbc.queryForObject("SELECT count(*) FROM company_memberships", Integer.class);

        service.createInvitation(command(company, "persona-sin-cuenta@example.com", CompanyRole.CASHIER), actor);

        assertEquals(1, invitationCount(company));
        assertEquals(membershipsBefore, jdbc.queryForObject("SELECT count(*) FROM company_memberships", Integer.class));
        // The Company DB has no user tables: profiles live in User Service and identities in Keycloak. audit_events
        // only stores internal IDs and codes (see AuditService), never the invitee's email.
        assertEquals(List.of("assistant_usage", "audit_events", "companies", "company_activity", "company_invitations", "company_memberships", "company_modules", "company_settings", "company_subscriptions", "document_audit_events", "flyway_schema_history", "month_closings",
            "outbox_events", "platform_accesses", "rejected_audit_messages",
            "subscription_checkouts", "subscription_payments", "subscription_trials", "tax_filings"),
            jdbc.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' ORDER BY 1", String.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM audit_events a WHERE a::text LIKE ?", Integer.class,
            "%persona-sin-cuenta%"));
    }

    // --- TC-08 ---

    @Test
    void tc08_storedHashMatchesGeneratedTokenAndRawTokenIsNotPersisted() {
        var actor = actor();
        var company = companyWith(actor, CompanyRole.OWNER);

        CreatedCompanyInvitation result = service.createInvitation(command(company, "token@example.com", CompanyRole.VIEWER), actor);

        String payload = jdbc.queryForObject("SELECT payload::text FROM outbox_events WHERE aggregate_id = ?",
            String.class, result.invitationId().toString());
        String raw = InvitationOutboxTestSupport.decryptAsConsumer(keys, InvitationOutboxTestSupport.readAsConsumer(payload));
        String storedHash = jdbc.queryForObject("SELECT token_hash FROM company_invitations WHERE id = ?", String.class,
            result.invitationId());
        assertTrue(tokens.matches(raw, storedHash));
        assertFalse(payload.contains(raw));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM company_invitations i WHERE i::text LIKE ?",
            Integer.class, "%" + raw + "%"));
        assertFalse(result.toString().contains(raw));
        assertFalse(result.toString().contains(storedHash));
    }

    // --- Utilities ---

    /**
     * Transaction 1: creates the invitation and stays open. Transaction 2 (another thread): tries the same
     * and gets blocked in PostgreSQL. When 1 commits, 2 must fail with a conflict.
     */
    private ServiceException race(Company company, String email, CurrentUserIdentity actor) throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> competitor = new TransactionTemplate(transactionManager).execute(status -> {
                service.createInvitation(command(company, email, CompanyRole.VIEWER), actor);
                Future<?> second = executor.submit(
                    () -> service.createInvitation(command(company, email, CompanyRole.BILLER), actor));
                awaitBlockedTransaction();
                return second;
            });
            var exception = assertThrows(ExecutionException.class, () -> competitor.get(30, TimeUnit.SECONDS));
            return assertInstanceOf(ServiceException.class, exception.getCause());
        } finally {
            executor.shutdownNow();
        }
    }

    private void awaitBlockedTransaction() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.onSpinWait();
        }
        fail("The concurrent transaction did not get to block");
    }

    private static CurrentUserIdentity actor() {
        UUID id = UUID.randomUUID();
        return new CurrentUserIdentity(id, "actor-" + id + "@example.com", true);
    }

    private Company companyWith(CurrentUserIdentity actor, CompanyRole role) {
        var company = companies.saveAndFlush(new Company("Empresa", "Empresa SRL", "123456789",
            CompanyType.PERSONA_JURIDICA, EconomicActivity.SERVICIOS, "contacto@example.com", "DO", "Santo Domingo",
            "Santo Domingo Este", "DOP", "Calle principal 1", UUID.randomUUID()));
        memberships.saveAndFlush(new CompanyMembership(company, actor.userId(), role));
        return company;
    }

    private static CreateCompanyInvitationCommand command(Company company, String email, CompanyRole role) {
        return new CreateCompanyInvitationCommand(company.getId(), email, role);
    }

    private CompanyInvitation overduePending(Company company, String email, CurrentUserIdentity actor) {
        Instant now = Instant.now();
        return invitations.saveAndFlush(new CompanyInvitation(company, email, CompanyRole.VIEWER,
            tokens.generate().tokenHash(), actor.userId(), now.minus(Duration.ofDays(3)), now.minus(Duration.ofDays(1))));
    }

    private void revoke(CreatedCompanyInvitation created) {
        var invitation = invitations.findById(created.invitationId()).orElseThrow();
        invitation.markRevoked(created.invitedBy(), Instant.now());
        invitations.saveAndFlush(invitation);
    }

    private int invitationCount(Company company) {
        return jdbc.queryForObject("SELECT count(*) FROM company_invitations WHERE company_id = ?", Integer.class, company.getId());
    }

    private int pendingCount(Company company, String email) {
        return jdbc.queryForObject("SELECT count(*) FROM company_invitations WHERE company_id = ? AND email = ? AND status = 'PENDING'",
            Integer.class, company.getId(), email);
    }

    private static void assertCode(ErrorCode code, org.junit.jupiter.api.function.Executable action) {
        var exception = assertThrows(ServiceException.class, action);
        assertEquals(code, exception.getCode());
    }
}
