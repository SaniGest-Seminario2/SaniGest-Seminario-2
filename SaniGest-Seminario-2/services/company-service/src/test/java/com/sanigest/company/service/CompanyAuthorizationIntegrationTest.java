package com.sanigest.company.service;

import static com.sanigest.company.enums.CompanyPermission.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.dtos.CompanyRequest;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.CompanyType;
import com.sanigest.company.enums.EconomicActivity;
import com.sanigest.company.enums.MembershipStatus;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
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
 * RBAC contra PostgreSQL real, usando los componentes internos (sin endpoints de prueba).
 * Usuario A: OWNER en 1, CASHIER en 2, VIEWER suspendido en 3. Usuario B: ADMIN en 1. Usuario C: sin membresías.
 */
@Testcontainers
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({CompanyAuthorizationService.class, com.sanigest.company.service.SubscriptionAccess.class, CompanyService.class, com.sanigest.company.service.SubscriptionService.class, com.sanigest.company.service.SubscriptionNotices.class, com.sanigest.company.service.OutboxEventService.class, com.sanigest.company.mappers.OutboxPayloadSerializer.class, com.sanigest.company.config.SubscriptionConfig.class, com.sanigest.company.service.AuditTrail.class, com.sanigest.company.config.ClockConfig.class})
@DirtiesContext
class CompanyAuthorizationIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    private static final UUID A = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();
    private static final UUID C = UUID.randomUUID();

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

        var first = companies.create(request("Empresa 1"), A);              // A: OWNER
        var second = companies.create(request("Empresa 2"), UUID.randomUUID());
        var third = companies.create(request("Empresa 3"), UUID.randomUUID());
        memberships.save(new CompanyMembership(first, B, CompanyRole.ADMIN));
        memberships.save(new CompanyMembership(second, A, CompanyRole.CASHIER));
        memberships.save(new CompanyMembership(third, A, CompanyRole.VIEWER));
        company1 = first.getId();
        company2 = second.getId();
        company3 = third.getId();
        setStatus(company3, A, MembershipStatus.SUSPENDED);
    }

    @Test
    void ownerAndAdminCanInviteInCompanyOne() {
        assertTrue(authorization.hasPermission(company1, A, MEMBERS_INVITE));
        assertTrue(authorization.hasPermission(company1, B, MEMBERS_INVITE));
        assertTrue(authorization.hasPermission(company1, A, COMPANY_OWNERSHIP_TRANSFER));
        assertFalse(authorization.hasPermission(company1, B, COMPANY_OWNERSHIP_TRANSFER));
        assertDenied(() -> authorization.requirePermission(company1, B, COMPANY_OWNERSHIP_TRANSFER));
    }

    @Test
    void permissionsInCompanyOneDoNotApplyToCompanyTwo() {
        assertFalse(authorization.hasPermission(company2, A, MEMBERS_INVITE));
        assertTrue(authorization.hasPermission(company2, A, PAYMENTS_CREATE));
        assertFalse(authorization.hasPermission(company2, B, COMPANY_READ));
        assertEquals(CompanyRole.CASHIER, authorization.requireActiveMembership(company2, A).role());
    }

    @Test
    void suspendedMembershipGrantsNothing() {
        for (CompanyPermission permission : CompanyPermission.values()) {
            assertFalse(authorization.hasPermission(company3, A, permission), permission.name());
        }
        assertDenied(() -> authorization.requireActiveMembership(company3, A));
    }

    @Test
    void userWithoutMembershipsHasNoPermissions() {
        for (long company : new long[] {company1, company2, company3, company3 + 1000}) {
            assertFalse(authorization.hasPermission(company, C, COMPANY_READ));
            assertDenied(() -> authorization.requireActiveMembership(company, C));
        }
    }

    @Test
    void statusChangesApplyToTheNextEvaluation() {
        assertTrue(authorization.hasPermission(company2, A, PAYMENTS_CREATE));

        setStatus(company2, A, MembershipStatus.SUSPENDED);
        assertFalse(authorization.hasPermission(company2, A, PAYMENTS_CREATE));

        setStatus(company2, A, MembershipStatus.INACTIVE);
        assertDenied(() -> authorization.requirePermission(company2, A, PAYMENTS_CREATE));

        setStatus(company3, A, MembershipStatus.ACTIVE);
        assertTrue(authorization.hasPermission(company3, A, PRODUCTS_READ));
        assertFalse(authorization.hasPermission(company3, A, PRODUCTS_UPDATE));
    }

    @Test
    void companyCreationStillRequiresNoPriorRole() {
        // C no tiene membresías; A tiene una membresía suspendida en la empresa 3.
        var ofC = companies.create(request("Empresa de C"), C).getId();
        var ofA = companies.create(request("Otra de A"), A).getId();

        assertTrue(authorization.hasPermission(ofC, C, COMPANY_OWNERSHIP_TRANSFER));
        assertTrue(authorization.hasPermission(ofA, A, COMPANY_OWNERSHIP_TRANSFER));
        // Ser OWNER de su nueva empresa no amplía nada en las demás.
        assertFalse(authorization.hasPermission(company1, C, COMPANY_READ));
        assertFalse(authorization.hasPermission(company3, A, COMPANY_READ));
        assertFalse(authorization.hasPermission(company2, A, MEMBERS_INVITE));
    }

    private void setStatus(long companyId, UUID userId, MembershipStatus status) {
        // No hay todavía casos de uso para cambiar el estado; se ajusta directamente en la base de prueba.
        jdbc.update("UPDATE company_memberships SET status = ? WHERE company_id = ? AND user_id = ?",
            status.name(), companyId, userId);
    }

    private static void assertDenied(org.junit.jupiter.api.function.Executable call) {
        assertEquals(ErrorCode.PERMISSION_DENIED, assertThrows(ServiceException.class, call).getCode());
    }

    private static CompanyRequest request(String name) {
        return new CompanyRequest(name, name + " SRL", "123456789", CompanyType.PERSONA_JURIDICA,
            EconomicActivity.SERVICIOS, "contacto@example.com", "Santo Domingo", "Santo Domingo Este", "DOP",
            "Calle principal 1");
    }
}
