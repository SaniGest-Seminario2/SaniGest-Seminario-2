package com.sanigest.company.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.dtos.command.CreateCompanyCommand;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.type.CompanyModule;
import com.sanigest.company.grpc.CompanyGrpcService;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.CreateCompanyRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.outbox.config.OutboxAutoConfiguration;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import jakarta.validation.Validator;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Company creation against a real PostgreSQL. Without @DataJpaTest's test transaction: each operation
 * commits or rolls back its own transaction and the results are verified with independent JDBC queries.
 */
@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ImportAutoConfiguration(OutboxAutoConfiguration.class)
@Import({CompanyService.class, CompanyModuleService.class, com.sanigest.company.service.SubscriptionService.class,
    com.sanigest.company.messaging.outbox.SubscriptionNoticeOutbox.class, com.sanigest.company.config.SubscriptionConfig.class,
    com.sanigest.company.service.CompanyAuthorizationService.class,
    com.sanigest.company.service.SubscriptionAccessService.class, com.sanigest.company.service.AuditService.class,
    com.sanigest.company.config.ClockConfig.class, LocalValidatorFactoryBean.class})
@DirtiesContext
class CompanyCreationIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    private static final UUID USER = UUID.fromString("88c969a5-0c6e-483a-a4ae-e92222c1be91");
    private static final String KEYCLOAK_SUBJECT = "63e6195e-36fb-4ebc-9dbf-b1411b7781a9";

    @Autowired private CompanyService companyService;
    @Autowired private CompanyMembershipRepository memberships;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private Validator validator;

    private final CurrentUserResolver resolver = mock(CurrentUserResolver.class);
    private CompanyGrpcService grpc;

    @BeforeEach
    void setUp() {
        jdbc.execute("DELETE FROM company_memberships");
        jdbc.execute("DELETE FROM companies");
        when(resolver.resolve()).thenReturn(new CurrentUserIdentity(USER, "carlos@example.com", true));
        grpc = new CompanyGrpcService(companyService, validator, resolver,
            org.mockito.Mockito.mock(com.sanigest.company.utils.facade.CompanyInvitationFacade.class),
            new com.sanigest.company.mappers.CompanyInvitationGrpcMapper(), org.mockito.Mockito.mock(com.sanigest.company.utils.facade.CompanyManagementFacade.class), new com.sanigest.company.mappers.CompanyManagementGrpcMapper());
    }

    @Test
    void tc01CreatesCompanyAndOwnerMembershipAtomically() {
        var response = create("Acme");

        assertEquals(USER.toString(), response.getOwnerId());
        assertNotEquals(KEYCLOAK_SUBJECT, response.getOwnerId());
        assertEquals("DO", response.getCountry());
        assertEquals("DO", jdbc.queryForObject("SELECT country FROM companies", String.class));
        assertEquals(1, count("companies"));
        assertEquals(USER.toString(),
            jdbc.queryForObject("SELECT owner_id FROM companies WHERE id = ?", String.class, response.getId()));

        Map<String, Object> membership = jdbc.queryForMap(
            "SELECT company_id, user_id, role, status FROM company_memberships");
        assertEquals(response.getId(), ((Number) membership.get("company_id")).longValue());
        assertEquals(USER, membership.get("user_id"));
        assertEquals("OWNER", membership.get("role"));
        assertEquals("ACTIVE", membership.get("status"));
    }

    @Test
    void storesOnlyTheModulesChosenWhenRegisteringWithWhatTheyNeed() {
        var created = companyService.create(request(Map.of(CompanyModule.POS, false, CompanyModule.WAREHOUSES, true,
            CompanyModule.ACCOUNTING, false, CompanyModule.BUDGETS, true)), USER);

        // WAREHOUSES was already on by default: nothing is stored.
        assertEquals(Map.of("POS", false, "ACCOUNTING", true, "BUDGETS", true), jdbc.queryForList(
                "SELECT module, enabled FROM company_modules WHERE company_id = ? AND updated_by = ?", created.getId(), USER)
            .stream().collect(Collectors.toMap(row -> (String) row.get("module"), row -> (Boolean) row.get("enabled"))));
    }

    @Test
    void aModuleThatCannotBeTurnedOffRejectsTheWholeRegistration() {
        var error = assertThrows(ServiceException.class,
            () -> companyService.create(request(Map.of(CompanyModule.SALES, false)), USER));
        assertEquals("module: moduleAlwaysOn", error.getMessage());
        assertEquals(0, count("companies"));
    }

    private static CreateCompanyCommand request(Map<CompanyModule, Boolean> modules) {
        var base = CompanyServiceTest.request();
        return new CreateCompanyCommand(base.name(), base.legalName(), base.taxId(), base.companyType(),
            base.economicActivity(), base.email(), base.country(), base.province(), base.municipality(), base.currency(),
            base.address(), modules);
    }

    @Test
    void tc02RollsBackCompanyWhenMembershipInsertFails() {
        jdbc.execute("""
            CREATE OR REPLACE FUNCTION reject_membership() RETURNS trigger AS $$
            BEGIN RAISE EXCEPTION 'membership insert rejected by test'; END $$ LANGUAGE plpgsql""");
        jdbc.execute("""
            CREATE TRIGGER reject_membership BEFORE INSERT ON company_memberships
            FOR EACH ROW EXECUTE FUNCTION reject_membership()""");
        long sequenceBefore = companySequence();
        try {
            var error = assertThrows(RuntimeException.class,
                () -> companyService.create(CompanyServiceTest.request(), USER));
            assertTrue(causeChainContains(error, "membership insert rejected by test"), "The membership must fail");
        } finally {
            jdbc.execute("DROP TRIGGER reject_membership ON company_memberships");
            jdbc.execute("DROP FUNCTION reject_membership()");
        }

        // The companies INSERT ran (the sequence moved forward; it is not rolled back) and PostgreSQL undid the row.
        assertTrue(companySequence() > sequenceBefore, "The companies INSERT should have run");
        assertEquals(0, count("companies"));
        assertEquals(0, count("company_memberships"));
    }

    @Test
    void tc03SameUserOwnsSeveralCompanies() {
        var first = create("Primera");
        var second = create("Segunda");

        assertNotEquals(first.getId(), second.getId());
        assertEquals(2, count("companies"));
        assertEquals(2, jdbc.queryForObject(
            "SELECT count(*) FROM company_memberships WHERE user_id = ? AND role = 'OWNER' AND status = 'ACTIVE'",
            Integer.class, USER));
    }

    @Test
    void tc04RejectsDuplicateMembershipForCompanyAndUser() {
        var company = companyService.create(CompanyServiceTest.request(), USER);

        assertThrows(DataIntegrityViolationException.class,
            () -> memberships.saveAndFlush(new CompanyMembership(company, USER, CompanyRole.VIEWER)));
        assertEquals(1, count("company_memberships"));
    }

    @Test
    void tc05RemoteIdentityFailurePersistsNothing() {
        for (var code : new ErrorCode[] {ErrorCode.UNAVAILABLE, ErrorCode.DEADLINE_EXCEEDED, ErrorCode.NOT_FOUND}) {
            doThrow(new ServiceException(code, "fallo")).when(resolver).resolve();

            var error = assertThrows(StatusRuntimeException.class, () -> create("Acme"));

            assertEquals(Status.Code.valueOf(code.name()), error.getStatus().getCode());
        }
        assertEquals(0, count("companies"));
        assertEquals(0, count("company_memberships"));
    }

    @Test
    void tc06ExistingRolesInOtherCompaniesAreKept() {
        var otherOwner = UUID.randomUUID();
        var store = companyService.create(CompanyServiceTest.request(), otherOwner);
        var branch = companyService.create(CompanyServiceTest.request(), otherOwner);
        memberships.save(new CompanyMembership(store, USER, CompanyRole.CASHIER));
        memberships.save(new CompanyMembership(branch, USER, CompanyRole.VIEWER));

        var created = create("Nueva");

        assertEquals("CASHIER", roleOf(store.getId()));
        assertEquals("VIEWER", roleOf(branch.getId()));
        assertEquals("OWNER", roleOf(created.getId()));
        assertEquals(1, jdbc.queryForObject(
            "SELECT count(*) FROM company_memberships WHERE user_id = ? AND role = 'OWNER'", Integer.class, USER));
    }

    private CompanyResponse create(String name) {
        var result = new AtomicReference<CompanyResponse>();
        var error = new AtomicReference<Throwable>();
        var jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject("s").build();
        try (var security = mockStatic(GrpcSecurityContext.class)) {
            security.when(GrpcSecurityContext::getJwt).thenReturn(jwt);
            grpc.createCompany(request(name),
                new StreamObserver<>() {
                    @Override public void onNext(CompanyResponse value) { result.set(value); }
                    @Override public void onError(Throwable throwable) { error.set(throwable); }
                    @Override public void onCompleted() { }
                });
        }
        if (error.get() instanceof StatusRuntimeException exception) throw exception;
        assertNull(error.get());
        return result.get();
    }

    private static CreateCompanyRequest request(String name) {
        return CreateCompanyRequest.newBuilder().setName(name).setLegalName(name + " SRL").setTaxId("401007551")
            .setCompanyType("PERSONA_JURIDICA").setEconomicActivity("SERVICIOS").setEmail("contacto@example.com")
            .setCountry("DO").setProvince("Santo Domingo").setMunicipality("Santo Domingo Este").setCurrency("DOP")
            .setAddress("Calle principal 1").build();
    }

    private long companySequence() {
        return jdbc.queryForObject(
            "SELECT COALESCE((SELECT last_value FROM pg_sequences WHERE sequencename = 'companies_id_seq'), 0)",
            Long.class);
    }

    private static boolean causeChainContains(Throwable error, String text) {
        for (var throwable = error; throwable != null; throwable = throwable.getCause()) {
            if (throwable.getMessage() != null && throwable.getMessage().contains(text)) return true;
        }
        return false;
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private String roleOf(long companyId) {
        return jdbc.queryForObject("SELECT role FROM company_memberships WHERE company_id = ? AND user_id = ?",
            String.class, companyId, USER);
    }
}
