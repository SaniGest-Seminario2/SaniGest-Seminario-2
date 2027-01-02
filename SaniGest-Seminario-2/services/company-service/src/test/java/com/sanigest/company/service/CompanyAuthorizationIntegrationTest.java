package com.sanigest.company.service;

import static com.sanigest.company.enums.permission.CompanyPermission.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.dtos.command.CreateCompanyCommand;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.company.enums.type.CompanyType;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.outbox.config.OutboxAutoConfiguration;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * RBAC against a real PostgreSQL, using the internal components (without test endpoints).
 * User A: OWNER in 1, CASHIER in 2, suspended VIEWER in 3. User B: ADMIN in 1. User C: no memberships.
 */
@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ImportAutoConfiguration(OutboxAutoConfiguration.class)
@Import({CompanyAuthorizationService.class, com.sanigest.company.service.SubscriptionAccessService.class,
    CompanyService.class, CompanyModuleService.class, com.sanigest.company.service.SubscriptionService.class,
    com.sanigest.company.messaging.outbox.SubscriptionNoticeOutbox.class, com.sanigest.company.config.SubscriptionConfig.class,
    com.sanigest.company.service.AuditService.class, com.sanigest.company.config.ClockConfig.class})
@DirtiesContext
class CompanyAuthorizationIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    private static final UUID USER_A = UUID.randomUUID();
    private static final UUID USER_B = UUID.randomUUID();
    private static final UUID USER_C = UUID.randomUUID();

    @Autowired private CompanyAuthorizationService authorization;
    @Autowired private CompanyService companies;
    @Autowired private CompanyMembershipRepository memberships;
    @Autowired private JdbcTemplate jdbc;

    private long company1;
    private long company2;
    private long company3;

    @BeforeEach
    void setUp() {
        jdbc.execute("DELETE FROM company_memberships");
        jdbc.execute("DELETE FROM companies");

        var first = companies.create(request("Empresa 1"), USER_A);              // A: OWNER
        var second = companies.create(request("Empresa 2"), UUID.randomUUID());
        var third = companies.create(request("Empresa 3"), UUID.randomUUID());
        memberships.save(new CompanyMembership(first, USER_B, CompanyRole.ADMIN));
        memberships.save(new CompanyMembership(second, USER_A, CompanyRole.CASHIER));
        memberships.save(new CompanyMembership(third, USER_A, CompanyRole.VIEWER));
        company1 = first.getId();
        company2 = second.getId();
        company3 = third.getId();
        setStatus(company3, USER_A, MembershipStatus.SUSPENDED);
    }

    @Test
    void ownerAndAdminCanInviteInCompanyOne() {
        assertTrue(authorization.hasPermission(company1, USER_A, MEMBERS_INVITE));
        assertTrue(authorization.hasPermission(company1, USER_B, MEMBERS_INVITE));
        assertTrue(authorization.hasPermission(company1, USER_A, COMPANY_OWNERSHIP_TRANSFER));
        assertFalse(authorization.hasPermission(company1, USER_B, COMPANY_OWNERSHIP_TRANSFER));
        assertDenied(() -> authorization.requirePermission(company1, USER_B, COMPANY_OWNERSHIP_TRANSFER));
    }

    @Test
    void permissionsInCompanyOneDoNotApplyToCompanyTwo() {
        assertFalse(authorization.hasPermission(company2, USER_A, MEMBERS_INVITE));
        assertTrue(authorization.hasPermission(company2, USER_A, PAYMENTS_CREATE));
        assertFalse(authorization.hasPermission(company2, USER_B, COMPANY_READ));
        assertEquals(CompanyRole.CASHIER, authorization.requireActiveMembership(company2, USER_A).role());
    }

    @Test
    void suspendedMembershipGrantsNothing() {
        for (CompanyPermission permission : CompanyPermission.values()) {
            assertFalse(authorization.hasPermission(company3, USER_A, permission), permission.name());
        }
        assertDenied(() -> authorization.requireActiveMembership(company3, USER_A));
    }

    @Test
    void userWithoutMembershipsHasNoPermissions() {
        for (long company : new long[] {company1, company2, company3, company3 + 1000}) {
            assertFalse(authorization.hasPermission(company, USER_C, COMPANY_READ));
            assertDenied(() -> authorization.requireActiveMembership(company, USER_C));
        }
    }

    @Test
    void statusChangesApplyToTheNextEvaluation() {
        assertTrue(authorization.hasPermission(company2, USER_A, PAYMENTS_CREATE));

        setStatus(company2, USER_A, MembershipStatus.SUSPENDED);
        assertFalse(authorization.hasPermission(company2, USER_A, PAYMENTS_CREATE));

        setStatus(company2, USER_A, MembershipStatus.INACTIVE);
        assertDenied(() -> authorization.requirePermission(company2, USER_A, PAYMENTS_CREATE));

        setStatus(company3, USER_A, MembershipStatus.ACTIVE);
        assertTrue(authorization.hasPermission(company3, USER_A, PRODUCTS_READ));
        assertFalse(authorization.hasPermission(company3, USER_A, PRODUCTS_UPDATE));
    }

    @Test
    void companyCreationStillRequiresNoPriorRole() {
        // C has no memberships; A has a suspended membership in company 3.
        var companyOfC = companies.create(request("Empresa de C"), USER_C).getId();
        var companyOfA = companies.create(request("Otra de A"), USER_A).getId();

        assertTrue(authorization.hasPermission(companyOfC, USER_C, COMPANY_OWNERSHIP_TRANSFER));
        assertTrue(authorization.hasPermission(companyOfA, USER_A, COMPANY_OWNERSHIP_TRANSFER));
        // Being OWNER of their new company extends nothing in the others.
        assertFalse(authorization.hasPermission(company1, USER_C, COMPANY_READ));
        assertFalse(authorization.hasPermission(company3, USER_A, COMPANY_READ));
        assertFalse(authorization.hasPermission(company2, USER_A, MEMBERS_INVITE));
    }

    private void setStatus(long companyId, UUID userId, MembershipStatus status) {
        // There are no use cases to change the status yet; it is adjusted directly in the test database.
        jdbc.update("UPDATE company_memberships SET status = ? WHERE company_id = ? AND user_id = ?",
            status.name(), companyId, userId);
    }

    private static void assertDenied(org.junit.jupiter.api.function.Executable call) {
        assertEquals(ErrorCode.PERMISSION_DENIED, assertThrows(ServiceException.class, call).getCode());
    }

    private static CreateCompanyCommand request(String name) {
        return new CreateCompanyCommand(name, name + " SRL", "123456789", CompanyType.PERSONA_JURIDICA,
            EconomicActivity.SERVICIOS, "contacto@example.com", "DO", "Santo Domingo", "Santo Domingo Este", "DOP",
            "Calle principal 1", java.util.Map.of());
    }
}
