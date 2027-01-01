package com.sanigest.company.grpc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.client.MemberProfileClient;
import com.sanigest.company.config.ClockConfig;
import com.sanigest.company.config.InvitationConfig;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.type.CompanyType;
import com.sanigest.company.mappers.CompanyInvitationGrpcMapper;
import com.sanigest.company.mappers.CompanyManagementGrpcMapper;
import com.sanigest.company.messaging.outbox.InvitationDeliveryOutbox;
import com.sanigest.company.metrics.CompanyOperationMetrics;
import com.sanigest.company.policy.CompanyRoleDelegationPolicy;
import com.sanigest.company.policy.MembershipManagementPolicy;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.security.ConfiguredInvitationEncryptionKeyProvider;
import com.sanigest.company.security.InvitationTokenEncryptionService;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.service.AuditService;
import com.sanigest.company.service.CompanyAuthorizationService;
import com.sanigest.company.service.CompanyInvitationService;
import com.sanigest.company.service.CompanyQueryService;
import com.sanigest.company.service.CompanyService;
import com.sanigest.company.service.CompanySettingsService;
import com.sanigest.company.service.InvitationManagementService;
import com.sanigest.company.service.InvitationOutboxTestSupport;
import com.sanigest.company.service.MembershipManagementService;
import com.sanigest.company.utils.facade.CompanyInvitationFacade;
import com.sanigest.company.utils.facade.CompanyManagementFacade;
import com.sanigest.contract.company.v1.*;
import com.sanigest.contract.user.v1.GetCurrentUserRequest;
import com.sanigest.contract.user.v1.GetUserProfilesRequest;
import com.sanigest.contract.user.v1.GetUserProfilesResponse;
import com.sanigest.contract.user.v1.UserProfile;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserServiceGrpc;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.grpc.user.UserServiceClient;
import com.sanigest.outbox.config.OutboxAutoConfiguration;
import com.sanigest.security.grpc.GrpcAuthenticationInterceptor;

import io.grpc.*;
import io.grpc.stub.StreamObserver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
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
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Query and administration RPCs end to end over gRPC: JWT validated again in Company Service, actor resolved by User
 * Service (internal UUID, never the sub or a message field), form validation, RBAC, gRPC codes, correlation propagation
 * and a real PostgreSQL.
 */
@Testcontainers
@DataJpaTest(properties = {
    InvitationOutboxTestSupport.TEST_KEY_PROPERTY,
    InvitationOutboxTestSupport.TEST_KEY_ID_PROPERTY
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(OutboxAutoConfiguration.class)
@Import({
    CompanyQueryService.class, InvitationManagementService.class, MembershipManagementService.class,
    com.sanigest.company.service.CompanyModuleService.class, com.sanigest.company.service.AuditLogService.class,
    com.sanigest.company.repository.AuditLogRepository.class,
    CompanyInvitationService.class, CompanyService.class, com.sanigest.company.service.SubscriptionService.class,
    com.sanigest.company.messaging.outbox.SubscriptionNoticeOutbox.class, com.sanigest.company.config.SubscriptionConfig.class,
    AuditService.class, InvitationDeliveryOutbox.class,
    CompanyAuthorizationService.class, com.sanigest.company.service.SubscriptionAccessService.class,
    CompanyRoleDelegationPolicy.class, MembershipManagementPolicy.class,
    InvitationTokenGenerator.class, InvitationConfig.class, ClockConfig.class, ConfiguredInvitationEncryptionKeyProvider.class,
    InvitationTokenEncryptionService.class,
    CompanySettingsService.class, com.sanigest.company.service.MonthClosingService.class,
    com.sanigest.company.repository.MonthClosingRepository.class, com.sanigest.company.service.TaxFilingService.class,
    com.sanigest.company.repository.TaxFilingRepository.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class CompanyManagementGrpcIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    @Autowired private CompanyQueryService queries;
    @Autowired private CompanySettingsService settingsService;
    @Autowired private com.sanigest.company.service.MonthClosingService monthClosing;
    @Autowired private com.sanigest.company.service.TaxFilingService taxFilings;
    @Autowired private com.sanigest.company.service.CompanyModuleService modules;
    @Autowired private com.sanigest.company.service.AuditLogService auditLog;
    @Autowired private InvitationManagementService invitationManagement;
    @Autowired private MembershipManagementService members;
    @Autowired private CompanyInvitationService invitations;
    @Autowired private CompanyService companyService;
    @Autowired private CompanyRepository companies;
    @Autowired private CompanyMembershipRepository memberships;
    @Autowired private JdbcTemplate jdbc;

    private final Map<String, UserResponse> users = new ConcurrentHashMap<>();
    /** Simulates User Service down only for GetUserProfiles (GetCurrentUser keeps responding). */
    private volatile boolean profilesUnavailable;
    private final List<AutoCloseable> resources = new ArrayList<>();
    private ValidatorFactory validation;
    private CompanyServiceClient client;

    @BeforeEach
    void startServers() throws Exception {
        var userServer = new GrpcServer(0, InsecureServerCredentials.create(), fakeUserService()).start();
        resources.add(userServer);
        var userChannel = new GrpcClient("localhost:" + userServer.port(), InsecureChannelCredentials.create());
        resources.add(userChannel);
        var userClient = new UserServiceClient(userChannel, Duration.ofSeconds(5));
        var resolver = new CurrentUserResolver(userClient);

        validation = Validation.buildDefaultValidatorFactory();
        var meters = new SimpleMeterRegistry();
        var facade = new CompanyManagementFacade(resolver, queries, invitationManagement, members,
            new CompanyOperationMetrics(meters), new MemberProfileClient(userClient), settingsService,
            mock(com.sanigest.company.service.SubscriptionBillingService.class),
            mock(com.sanigest.company.service.CompanyActivityService.class),
            monthClosing, taxFilings, modules, auditLog);
        var grpc = new CompanyGrpcService(companyService, validation.getValidator(), resolver,
            new CompanyInvitationFacade(resolver, invitations, mock(com.sanigest.company.service.AcceptInvitationService.class),
                new com.sanigest.company.metrics.InvitationAcceptanceMetrics(meters)),
            new CompanyInvitationGrpcMapper(), facade, new CompanyManagementGrpcMapper());
        var companyServer = new GrpcServer(0, InsecureServerCredentials.create(),
            ServerInterceptors.intercept(grpc, new GrpcAuthenticationInterceptor(decoder()), CorrelationId.serverInterceptor()))
            .start();
        resources.add(companyServer);
        var companyChannel = new GrpcClient("localhost:" + companyServer.port(), InsecureChannelCredentials.create());
        resources.add(companyChannel);
        client = new CompanyServiceClient(companyChannel, Duration.ofSeconds(10));
    }

    @AfterEach
    void stopServers() throws Exception {
        for (int i = resources.size() - 1; i >= 0; i--) resources.get(i).close();
        validation.close();
    }

    @Test
    void newRpcsRequireAValidJwt() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var request = GetCompanyRequest.newBuilder().setCompanyId(company.getId()).build();

        assertEquals(Status.Code.UNAUTHENTICATED, failure("Bearer desconocido", client::getCompany, request).getCode());
        assertEquals(Status.Code.UNAUTHENTICATED, failure("", client::getCompany, request).getCode());
    }

    @Test
    void myCompaniesPermissionsAndChecksUseTheInternalUserFromTheJwt() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);

        var mine = call(owner, client::listMyCompanies, ListMyCompaniesRequest.getDefaultInstance());
        assertEquals(1, mine.getCompaniesCount());
        assertEquals(CompanyRole.COMPANY_ROLE_OWNER, mine.getCompanies(0).getRole());

        var response = call(owner, client::getMyMembership,
            GetMyMembershipRequest.newBuilder().setCompanyId(company.getId()).build());
        assertEquals(owner.id.toString(), response.getUserId(),
            "Internal UUID from User Service, not the Keycloak sub");

        var permissions = call(owner, client::getMyPermissions,
            GetMyPermissionsRequest.newBuilder().setCompanyId(company.getId()).build());
        assertTrue(permissions.getPermissionsList().contains("COMPANY_OWNERSHIP_TRANSFER"));

        var check = call(owner, checkPermissions(), CheckPermissionsRequest.newBuilder()
            .setCompanyId(company.getId()).addPermissions("MEMBERS_REMOVE").addPermissions("COMPANY_OWNERSHIP_TRANSFER").build());
        assertTrue(check.getAllowed());

        var stranger = user("stranger");
        var denied = call(stranger, checkPermissions(), CheckPermissionsRequest.newBuilder()
            .setCompanyId(company.getId()).addPermissions("COMPANY_READ").build());
        assertFalse(denied.getAllowed());
        assertEquals(CompanyRole.COMPANY_ROLE_UNSPECIFIED, denied.getRole());

        var unknown = failure(owner, checkPermissions(), CheckPermissionsRequest.newBuilder()
            .setCompanyId(company.getId()).addPermissions("NO_EXISTE").build());
        assertEquals(Status.Code.INVALID_ARGUMENT, unknown.getCode());
    }

    @Test
    void denialDoesNotRevealWhetherTheCompanyExists() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var stranger = user("stranger");

        var existing = failure(stranger, client::getCompany,
            GetCompanyRequest.newBuilder().setCompanyId(company.getId()).build());
        var missing = failure(stranger, client::getCompany,
            GetCompanyRequest.newBuilder().setCompanyId(987_654_321L).build());
        assertEquals(Status.Code.PERMISSION_DENIED, existing.getCode());
        assertEquals(existing.getCode(), missing.getCode());
        assertEquals(existing.getDescription(), missing.getDescription());
    }

    @Test
    void memberAdministrationOverGrpcIsAuditedWithTheCorrelationId() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var cashier = user("cashier");
        memberships.saveAndFlush(new CompanyMembership(company, cashier.id, com.sanigest.company.enums.permission.CompanyRole.CASHIER));

        var changed = Context.current().withValue(CorrelationId.CONTEXT_KEY, "corr-role-change-1").call(() ->
            call(owner, client::updateMemberRole, UpdateMemberRoleRequest.newBuilder()
                .setCompanyId(company.getId()).setUserId(cashier.id.toString()).setRole(CompanyRole.COMPANY_ROLE_BILLER).build()));
        assertEquals(CompanyRole.COMPANY_ROLE_BILLER, changed.getRole());
        assertEquals("corr-role-change-1", jdbc.queryForObject(
            "SELECT correlation_id FROM audit_events WHERE company_id = ? AND action = 'MEMBER_ROLE_CHANGED'", String.class,
            company.getId()));

        var target = MemberActionRequest.newBuilder().setCompanyId(company.getId()).setUserId(cashier.id.toString()).build();
        assertEquals(MembershipStatus.MEMBERSHIP_STATUS_SUSPENDED,
            call(owner, client::suspendMember, target).getStatus());
        assertEquals(MembershipStatus.MEMBERSHIP_STATUS_ACTIVE,
            call(owner, client::reactivateMember, target).getStatus());
        // The member can neither manage nor elevate themselves.
        assertEquals(Status.Code.PERMISSION_DENIED,
            failure(cashier, client::updateMemberRole, UpdateMemberRoleRequest.newBuilder()
                .setCompanyId(company.getId()).setUserId(cashier.id.toString()).setRole(CompanyRole.COMPANY_ROLE_ADMIN).build())
                .getCode());
        assertEquals(MembershipStatus.MEMBERSHIP_STATUS_INACTIVE,
            call(owner, client::removeMember, target).getStatus());

        var page = call(owner, client::listMembers,
            ListMembersRequest.newBuilder().setCompanyId(company.getId()).build());
        assertEquals(1, page.getPage().getTotalElements(), "The removed member does not appear by default");
        assertEquals(20, page.getPage().getSize());
    }

    @Test
    void listMembersIncludesNameAndEmailAndSearchesThem() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var cashier = user("marta");
        memberships.saveAndFlush(new CompanyMembership(company, cashier.id, com.sanigest.company.enums.permission.CompanyRole.CASHIER));

        var all = call(owner, client::listMembers, ListMembersRequest.newBuilder().setCompanyId(company.getId()).build());
        assertEquals(2, all.getMembersCount());
        var marta = all.getMembersList().stream().filter(response -> response.getUserId().equals(cashier.id.toString()))
            .findFirst().orElseThrow();
        assertEquals("marta", marta.getFirstName());
        assertEquals("Pérez", marta.getLastName());
        assertEquals(cashier.token + "@example.com", marta.getEmail());
        assertTrue(marta.hasJoinedAt());

        var byName = call(owner, client::listMembers, ListMembersRequest.newBuilder().setCompanyId(company.getId())
            .setQuery("  MARTA ").build());
        assertEquals(1, byName.getPage().getTotalElements());
        assertEquals(cashier.id.toString(), byName.getMembers(0).getUserId());

        var byEmailAndRole = call(owner, client::listMembers, ListMembersRequest.newBuilder()
            .setCompanyId(company.getId()).setQuery("example.com").setRole(CompanyRole.COMPANY_ROLE_OWNER).build());
        assertEquals(1, byEmailAndRole.getPage().getTotalElements());
        assertEquals(owner.id.toString(), byEmailAndRole.getMembers(0).getUserId());

        var none = call(owner, client::listMembers, ListMembersRequest.newBuilder().setCompanyId(company.getId())
            .setQuery("nadie").build());
        assertEquals(0, none.getMembersCount());
        assertEquals(0, none.getPage().getTotalElements());

        // Without MEMBERS_READ there is no search (nor is User Service queried).
        var outsider = user("outsider");
        assertEquals(Status.Code.PERMISSION_DENIED, failure(outsider, client::listMembers,
            ListMembersRequest.newBuilder().setCompanyId(company.getId()).setQuery("marta").build()).getCode());

        var tooLong = failure(owner, client::listMembers, ListMembersRequest.newBuilder()
            .setCompanyId(company.getId()).setQuery("x".repeat(101)).build());
        assertEquals(Status.Code.INVALID_ARGUMENT, tooLong.getCode());
    }

    @Test
    void listMembersDegradesWithoutProfilesButSearchFailsWhenUserServiceIsDown() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        profilesUnavailable = true;

        var page = call(owner, client::listMembers, ListMembersRequest.newBuilder().setCompanyId(company.getId()).build());
        assertEquals(1, page.getMembersCount());
        assertFalse(page.getMembers(0).hasEmail(), "Without User Service the list goes on, without a profile");

        assertEquals(Status.Code.UNAVAILABLE, failure(owner, client::listMembers,
            ListMembersRequest.newBuilder().setCompanyId(company.getId()).setQuery("owner").build()).getCode());
    }

    @Test
    void shapeErrorsAreInvalidArgumentWithFieldDetails() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);

        var status = failure(owner, client::updateMemberRole, UpdateMemberRoleRequest.newBuilder()
            .setCompanyId(0).setUserId("no-uuid").build());
        assertEquals(Status.Code.INVALID_ARGUMENT, status.getCode());
        assertTrue(status.getDescription().contains("companyId"), status.getDescription());
        assertTrue(status.getDescription().contains("userId"), status.getDescription());
        assertTrue(status.getDescription().contains("role"), status.getDescription());

        var tooBig = failure(owner, client::listMembers,
            ListMembersRequest.newBuilder().setCompanyId(company.getId()).setSize(101).build());
        assertEquals(Status.Code.INVALID_ARGUMENT, tooBig.getCode());
    }

    @Test
    void invitationLifecycleOverGrpc() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var created = call(owner, client::createInvitation, CreateInvitationRequest.newBuilder()
            .setCompanyId(company.getId()).setEmail("nuevo@example.com").setRole(CompanyRole.COMPANY_ROLE_VIEWER).build());

        var cooldown = failure(owner, client::resendInvitation, ResendInvitationRequest.newBuilder()
            .setCompanyId(company.getId()).setInvitationId(created.getId()).build());
        assertEquals(Status.Code.RESOURCE_EXHAUSTED, cooldown.getCode());

        var listed = call(owner, client::listInvitations, ListInvitationsRequest.newBuilder()
            .setCompanyId(company.getId()).setStatus(InvitationStatus.INVITATION_STATUS_PENDING).build());
        assertEquals(1, listed.getInvitationsCount());

        var revoked = call(owner, client::revokeInvitation, RevokeInvitationRequest.newBuilder()
            .setCompanyId(company.getId()).setInvitationId(created.getId()).build());
        assertEquals(InvitationStatus.INVITATION_STATUS_REVOKED, revoked.getStatus());
        assertEquals(owner.id.toString(), revoked.getRevokedBy());

        var recipient = user("nuevo");
        users.put(recipient.token, users.get(recipient.token).toBuilder().setEmail("nuevo@example.com").build());
        var mine = call(recipient, client::listMyInvitations, ListMyInvitationsRequest.getDefaultInstance());
        assertEquals(0, mine.getInvitationsCount(), "A revoked invitation is no longer shown");
    }

    @Test
    void transferOwnershipOverGrpc() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var admin = user("admin");
        memberships.saveAndFlush(new CompanyMembership(company, admin.id, com.sanigest.company.enums.permission.CompanyRole.ADMIN));

        var result = call(owner, client::transferOwnership, TransferOwnershipRequest.newBuilder()
            .setCompanyId(company.getId()).setNewOwnerUserId(admin.id.toString()).build());

        assertEquals(CompanyRole.COMPANY_ROLE_ADMIN, result.getPreviousOwner().getRole());
        assertEquals(CompanyRole.COMPANY_ROLE_OWNER, result.getNewOwner().getRole());
        var company2 = call(admin, client::getCompany,
            GetCompanyRequest.newBuilder().setCompanyId(company.getId()).build());
        assertEquals(admin.id.toString(), company2.getOwnerId());
    }

    // --- Utilities ---------------------------------------------------------------------------------------------

    @FunctionalInterface
    private interface Rpc<Q, R> {
        void invoke(Q request, String authorization, StreamObserver<R> observer);
    }

    /** checkPermissions has a blocking and an asynchronous variant: the target type picks the asynchronous one. */
    // --- Company settings -------------------------------------------------------------------------

    private static UpdateCompanySettingsRequest.Builder settingsRequest(long companyId, long version) {
        return UpdateCompanySettingsRequest.newBuilder().setCompanyId(companyId).setVersion(version)
            .setGeneral(GeneralSettings.newBuilder().setLanguage("es-DO").setTimezone("America/Santo_Domingo")
                .setFiscalYearStartMonth(4).setQuantityDecimals(3))
            .setFiscal(FiscalSettings.newBuilder().setItbisRate("16").setInvoicingMode("ELECTRONIC")
                .addEnabledReceiptTypes("B02").addEnabledReceiptTypes("B01"))
            .setFinance(FinanceSettings.newBuilder().setDefaultCreditTermDays(45))
            .setInventory(InventorySettings.newBuilder().setLowStockAlert(true))
            .setDocuments(DocumentSettings.newBuilder().setInvoiceDisplayName("Ferretería Sol")
                .setInvoiceFooter("Gracias").setQuotePrefix("COT-").setReceiptPrefix("REC-"));
    }

    @Test
    void settingsStartWithDefaultsAndVersionZero() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);

        var settings = call(owner, client::getCompanySettings,
            GetCompanySettingsRequest.newBuilder().setCompanyId(company.getId()).build());

        assertEquals(0, settings.getVersion());
        assertEquals("es-DO", settings.getGeneral().getLanguage());
        assertEquals(2, settings.getGeneral().getQuantityDecimals());
        assertEquals("18.00", settings.getFiscal().getItbisRate());
        assertEquals("UNSET", settings.getFiscal().getInvoicingMode());
        assertEquals(0, settings.getFiscal().getEnabledReceiptTypesCount());
        assertEquals(30, settings.getFinance().getDefaultCreditTermDays());
        assertTrue(settings.getInventory().getLowStockAlert());
        assertEquals(List.of(30, 15, 7), settings.getInventory().getExpiryAlertDaysList());
        assertEquals(company.getName(), settings.getDocuments().getInvoiceDisplayName());
        assertEquals("COT-", settings.getDocuments().getQuotePrefix());
        assertFalse(settings.hasUpdatedAt());
        assertEquals("", settings.getUpdatedBy());
    }

    @Test
    void ownerSavesSettingsWithOptimisticVersionAndTheChangeIsAudited() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);

        var saved = call(owner, client::updateCompanySettings, settingsRequest(company.getId(), 0).build());
        assertEquals(1, saved.getVersion());
        assertEquals("16.00", saved.getFiscal().getItbisRate());
        assertEquals(List.of("B01", "B02"), saved.getFiscal().getEnabledReceiptTypesList(), "stable order, without repeats");
        assertEquals(45, saved.getFinance().getDefaultCreditTermDays());
        assertTrue(saved.getInventory().getLowStockAlert());
        assertEquals(owner.id.toString(), saved.getUpdatedBy(), "Internal UUID from the JWT, never from the message");
        assertTrue(saved.hasUpdatedAt());

        var read = call(owner, client::getCompanySettings,
            GetCompanySettingsRequest.newBuilder().setCompanyId(company.getId()).build());
        assertEquals(saved, read);

        // Another tab with the old version: 409 without applying anything.
        var stale = failure(owner, client::updateCompanySettings, settingsRequest(company.getId(), 0)
            .setInventory(InventorySettings.newBuilder().setLowStockAlert(false)).build());
        assertEquals(Status.Code.ALREADY_EXISTS, stale.getCode());

        // Saving without changes neither raises the version nor audits.
        assertEquals(1, call(owner, client::updateCompanySettings, settingsRequest(company.getId(), 1).build()).getVersion());

        var changed = call(owner, client::updateCompanySettings, settingsRequest(company.getId(), 1)
            .setFinance(FinanceSettings.newBuilder().setDefaultCreditTermDays(60)).build());
        assertEquals(2, changed.getVersion());
        assertEquals("Ferretería Sol", changed.getDocuments().getInvoiceDisplayName());

        assertEquals(List.of("version=1", "version=2"), jdbc.queryForList(
            "SELECT details FROM audit_events WHERE company_id = ? AND action = 'COMPANY_SETTINGS_UPDATED' "
                + "ORDER BY occurred_at", String.class, company.getId()));
    }

    @Test
    void negativeStockIsOffUntilTheCompanyTurnsItOnAndTravelsWithThePermissions() throws Exception {
        var owner = user("owner");
        long company = companyOwnedBy(owner).getId();
        var check = CheckPermissionsRequest.newBuilder().setCompanyId(company).addPermissions("INVOICES_CREATE").build();
        assertFalse(call(owner, checkPermissions(), check).getAllowNegativeStock());

        call(owner, client::updateCompanySettings, settingsRequest(company, 0).build());
        assertFalse(call(owner, checkPermissions(), check).getAllowNegativeStock());

        var saved = call(owner, client::updateCompanySettings, settingsRequest(company, 1)
            .setInventory(InventorySettings.newBuilder().setAllowNegativeStock(true)).build());
        assertTrue(saved.getInventory().getAllowNegativeStock());
        assertTrue(call(owner, checkPermissions(), check).getAllowNegativeStock());
        assertFalse(call(user("stranger"), checkPermissions(), check).getAllowNegativeStock());
    }

    @Test
    void eachCompanyDecidesHowManyDaysBeforeExpiryItIsWarned() throws Exception {
        var owner = user("owner");
        long company = companyOwnedBy(owner).getId();
        long other = companyOwnedBy(owner).getId();

        var saved = call(owner, client::updateCompanySettings, withAlertDays(company, 0, 10, 60, 10));
        assertEquals(List.of(60, 10), saved.getInventory().getExpiryAlertDaysList(), "from most to fewest, without repeats");
        assertEquals(1, call(owner, client::updateCompanySettings, withAlertDays(company, 1, 60, 10)).getVersion(),
            "the same days are not a change");
        assertEquals(List.of(30, 15, 7), call(owner, client::getCompanySettings,
            GetCompanySettingsRequest.newBuilder().setCompanyId(other).build()).getInventory().getExpiryAlertDaysList());

        for (int[] days : new int[][] {{0}, {-1}, {366}, {1, 2, 3, 4, 5, 6}}) {
            var rejected = failure(owner, client::updateCompanySettings, withAlertDays(company, 1, days));
            assertEquals(Status.Code.INVALID_ARGUMENT, rejected.getCode());
            assertEquals("inventory.expiryAlertDays: alertDays(count=5|max=365)", rejected.getDescription());
        }

        assertEquals(List.of(), call(owner, client::updateCompanySettings, withAlertDays(company, 1)).getInventory()
            .getExpiryAlertDaysList(), "none turns the warning off");
        assertEquals(List.of(), call(owner, client::getCompanySettings,
            GetCompanySettingsRequest.newBuilder().setCompanyId(company).build()).getInventory().getExpiryAlertDaysList());
    }

    private static UpdateCompanySettingsRequest withAlertDays(long company, long version, int... days) {
        var inventory = InventorySettings.newBuilder();
        for (int alertDay : days) inventory.addExpiryAlertDays(alertDay);
        return settingsRequest(company, version).setInventory(inventory).build();
    }

    @Test
    void aModuleIsSwitchedOverGrpcAndTravelsWithThePermissions() throws Exception {
        var owner = user("owner");
        long company = companyOwnedBy(owner).getId();

        var switched = call(owner, client::updateCompanyModule,
            UpdateCompanyModuleRequest.newBuilder().setCompanyId(company).setModule("POS").setEnabled(false).build());
        var listed = call(owner, client::listCompanyModules,
            ListCompanyModulesRequest.newBuilder().setCompanyId(company).build());

        assertEquals(switched, listed);
        assertEquals(CompanyModuleState.newBuilder().setModule("POS").setPlan("BASIC").build(),
            listed.getModulesList().stream().filter(state -> state.getModule().equals("POS")).findFirst().orElseThrow());
        assertEquals(List.of("ACCOUNTING"), listed.getModulesList().stream()
            .filter(state -> state.getModule().equals("BUDGETS")).findFirst().orElseThrow().getRequirementsList());
        assertTrue(call(owner, client::getMyPermissions, GetMyPermissionsRequest.newBuilder().setCompanyId(company).build())
            .getDisabledModulesList().contains("POS"));
        for (String module : List.of("", "CASINO", "SALES")) {
            assertEquals(Status.Code.INVALID_ARGUMENT, failure(owner, client::updateCompanyModule,
                UpdateCompanyModuleRequest.newBuilder().setCompanyId(company).setModule(module).build()).getCode(), module);
        }
        assertEquals(Status.Code.PERMISSION_DENIED, failure(user("stranger"), client::listCompanyModules,
            ListCompanyModulesRequest.newBuilder().setCompanyId(company).build()).getCode());
    }

    @Test
    void theAuditLogTellsWhoDidItAndOnlyToWhoeverMayReadIt() throws Exception {
        var owner = user("owner");
        long company = companyOwnedBy(owner).getId();
        call(owner, client::updateCompanyModule,
            UpdateCompanyModuleRequest.newBuilder().setCompanyId(company).setModule("POS").setEnabled(false).build());

        var log = call(owner, client::listAuditLog, ListAuditLogRequest.newBuilder().setCompanyId(company)
            .setDocumentType("MODULE").build());
        assertEquals(1, log.getPage().getTotalElements());
        assertEquals(50, log.getPage().getSize());
        var entry = log.getEntries(0);
        assertEquals("COMPANY_MODULE_CHANGED", entry.getAction());
        assertEquals("POS", entry.getDocumentId());
        assertFalse(entry.getActorUserId().isEmpty());
        assertFalse(entry.getActorName().isEmpty());
        assertEquals(AuditLogChange.newBuilder().setField("enabled").setAfter("false").build(), entry.getChanges(0));

        profilesUnavailable = true;
        assertEquals("", call(owner, client::listAuditLog, ListAuditLogRequest.newBuilder().setCompanyId(company).build())
            .getEntries(0).getActorName());
        var invalid = failure(owner, client::listAuditLog, ListAuditLogRequest.newBuilder().setCompanyId(company)
            .setFrom("ayer").setActorUserId("x").setDocumentId("1").setAction("a b").build());
        assertEquals(Status.Code.INVALID_ARGUMENT, invalid.getCode());
        for (String field : List.of("from: invalidDate", "actorUserId: invalidUuid", "documentType: required",
                "action: invalidValue")) {
            assertTrue(invalid.getDescription().contains(field), invalid.getDescription());
        }
        assertEquals(Status.Code.PERMISSION_DENIED, failure(user("stranger"), client::listAuditLog,
            ListAuditLogRequest.newBuilder().setCompanyId(company).build()).getCode());
    }

    @Test
    void aMonthIsClosedAndReopenedOverGrpcAndTravelsWithThePermissions() throws Exception {
        var owner = user("owner");
        long company = companyOwnedBy(owner).getId();
        var lastMonth = java.time.YearMonth.now(java.time.ZoneId.of("America/Santo_Domingo")).minusMonths(1);
        var check = CheckPermissionsRequest.newBuilder().setCompanyId(company).addPermissions("INVOICES_CREATE").build();

        var initial = call(owner, client::getMonthClosing, GetMonthClosingRequest.newBuilder().setCompanyId(company).build());
        assertEquals("", initial.getClosedThrough());
        assertEquals(lastMonth.toString(), initial.getLastClosableMonth());
        assertEquals("", call(owner, checkPermissions(), check).getClosedThrough());

        var closed = call(owner, client::closeMonth,
            CloseMonthRequest.newBuilder().setCompanyId(company).setMonth(lastMonth.toString()).build());
        assertEquals(lastMonth.atEndOfMonth().toString(), closed.getClosedThrough());
        assertTrue(closed.getEvents(0).getClosed());
        assertFalse(closed.getEvents(0).getActorName().isBlank());
        assertEquals(closed.getClosedThrough(), call(owner, checkPermissions(), check).getClosedThrough());
        // Whoever is not a member finds out nothing.
        assertEquals("", call(user("stranger"), checkPermissions(), check).getClosedThrough());

        profilesUnavailable = true;
        var reopened = call(owner, client::reopenMonth, ReopenMonthRequest.newBuilder().setCompanyId(company)
            .setMonth(lastMonth.toString()).setReason(" Faltó una compra ").build());
        assertEquals(lastMonth.atDay(1).minusDays(1).toString(), reopened.getClosedThrough());
        assertEquals("Faltó una compra", reopened.getEvents(0).getReason());
        assertEquals("", reopened.getEvents(0).getActorName(), "without User Service, closing works without names");

        var shape = failure(owner, client::reopenMonth,
            ReopenMonthRequest.newBuilder().setCompanyId(company).setMonth("2026-13").setReason("ya").build());
        assertEquals(Status.Code.INVALID_ARGUMENT, shape.getCode());
        assertEquals("month: invalidMonth; reason: charactersBetween(min=5|max=300)", shape.getDescription());
    }

    @Test
    void aFilingIsMarkedAndUndoneOverGrpc() throws Exception {
        var owner = user("owner");
        long company = companyOwnedBy(owner).getId();
        var today = java.time.LocalDate.now(java.time.ZoneId.of("America/Santo_Domingo"));
        var month = java.time.YearMonth.from(today).minusMonths(1).toString();

        var marked = call(owner, client::markTaxFiling, MarkTaxFilingRequest.newBuilder().setCompanyId(company)
            .setMonth(month).setForm("IT1").setFiledOn(today.toString()).build());
        assertEquals("IT1", marked.getFilings(0).getForm());
        assertEquals(today.toString(), marked.getFilings(0).getFiledOn());
        assertFalse(marked.getFilings(0).getActorName().isBlank());

        var undone = call(owner, client::undoTaxFiling,
            UndoTaxFilingRequest.newBuilder().setCompanyId(company).setMonth(month).setForm("IT1").build());
        assertEquals(0, undone.getFilingsCount());
        assertEquals(List.of(false, true), undone.getEventsList().stream().map(TaxFilingEvent::getFiled).toList());
        assertEquals(undone, call(owner, client::getTaxFilings,
            GetTaxFilingsRequest.newBuilder().setCompanyId(company).setMonth(month).build()));

        var shape = failure(owner, client::markTaxFiling,
            MarkTaxFilingRequest.newBuilder().setCompanyId(company).setMonth(month).setForm("609").setFiledOn("ayer").build());
        assertEquals("filedOn: invalidDate; form: taxForm", shape.getDescription());
    }

    @Test
    void invalidSettingsReportEveryNestedFieldAndNothingIsSaved() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);

        var invalid = failure(owner, client::updateCompanySettings, settingsRequest(company.getId(), 0)
            .setGeneral(settingsRequest(0, 0).getGeneral().toBuilder().setFiscalYearStartMonth(2).setQuantityDecimals(5))
            .setFiscal(FiscalSettings.newBuilder().setItbisRate("100.01").setInvoicingMode("UNSET")
                .addEnabledReceiptTypes("B04"))
            .setFinance(FinanceSettings.newBuilder().setDefaultCreditTermDays(400))
            .setDocuments(settingsRequest(0, 0).getDocuments().toBuilder().setQuotePrefix("cot").setReceiptPrefix("")
                .setInvoiceFooter("x".repeat(301)))
            .build());

        assertEquals(Status.Code.INVALID_ARGUMENT, invalid.getCode());
        String details = invalid.getDescription();
        for (String expected : List.of(
                "general.fiscalYearStartMonth: fiscalYearStart",
                "general.quantityDecimals: between(min=0|max=4)",
                "fiscal.itbisRate: itbisRate",
                "fiscal.enabledReceiptTypes: valueNotAllowedList(values=B01, B02, B14, B15)",
                "finance.defaultCreditTermDays: wholeNumberBetween(min=1|max=365)",
                "documents.quotePrefix: invalidPrefix",
                "documents.receiptPrefix: required",
                "documents.invoiceFooter: maxCharacters(max=300)")) {
            assertTrue(details.contains(expected), () -> "Missing «" + expected + "» in: " + details);
        }

        var missingSection = failure(owner, client::updateCompanySettings,
            settingsRequest(company.getId(), 0).clearFinance().build());
        assertEquals("finance: required", missingSection.getDescription());

        assertEquals(0, call(owner, client::getCompanySettings,
            GetCompanySettingsRequest.newBuilder().setCompanyId(company.getId()).build()).getVersion());
    }

    @Test
    void settingsRespectRolesAndDoNotRevealOtherCompanies() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var admin = user("admin");
        var accountant = user("accountant");
        var cashier = user("cashier");
        var stranger = user("stranger");
        memberships.saveAndFlush(new CompanyMembership(company, admin.id, com.sanigest.company.enums.permission.CompanyRole.ADMIN));
        memberships.saveAndFlush(new CompanyMembership(company, accountant.id,
            com.sanigest.company.enums.permission.CompanyRole.ACCOUNTANT));
        memberships.saveAndFlush(new CompanyMembership(company, cashier.id, com.sanigest.company.enums.permission.CompanyRole.CASHIER));
        var get = GetCompanySettingsRequest.newBuilder().setCompanyId(company.getId()).build();

        assertEquals(1, call(admin, client::updateCompanySettings, settingsRequest(company.getId(), 0).build()).getVersion());
        assertEquals(1, call(accountant, client::getCompanySettings, get).getVersion());
        assertEquals(Status.Code.PERMISSION_DENIED,
            failure(accountant, client::updateCompanySettings, settingsRequest(company.getId(), 1).build()).getCode());
        // Any member reads it (the forms use its values); only OWNER and ADMIN change it.
        assertEquals(1, call(cashier, client::getCompanySettings, get).getVersion());
        assertEquals(Status.Code.PERMISSION_DENIED,
            failure(cashier, client::updateCompanySettings, settingsRequest(company.getId(), 1).build()).getCode());
        var foreign = failure(stranger, client::getCompanySettings, get);
        var missing = failure(stranger, client::getCompanySettings,
            GetCompanySettingsRequest.newBuilder().setCompanyId(987_654_321L).build());
        assertEquals(Status.Code.PERMISSION_DENIED, foreign.getCode());
        assertEquals(foreign.getDescription(), missing.getDescription());
        assertEquals(Status.Code.UNAUTHENTICATED, failure("", client::getCompanySettings, get).getCode());
    }

    @Test
    void invoiceSenderIsReadableByAnyMemberAndExposesOnlyWhatAnInvoiceNeeds() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var cashier = user("cashier");
        var stranger = user("stranger");
        memberships.saveAndFlush(new CompanyMembership(company, cashier.id, com.sanigest.company.enums.permission.CompanyRole.CASHIER));
        var get = GetInvoiceSenderRequest.newBuilder().setCompanyId(company.getId()).build();
        Rpc<GetInvoiceSenderRequest, InvoiceSenderResponse> sender = client::getInvoiceSender;

        // Without saved settings: trade name and sending turned off.
        var defaults = call(cashier, sender, get);
        assertEquals("Comercial del Caribe", defaults.getDisplayName());
        assertEquals("contacto@example.com", defaults.getEmail());
        assertFalse(defaults.getEmailInvoiceOnIssue());
        assertEquals(company.getLegalName(), defaults.getLegalName());
        assertEquals(company.getAddress(), defaults.getAddress());
        assertEquals(company.getMunicipality(), defaults.getMunicipality());
        assertEquals(company.getProvince(), defaults.getProvince());
        assertEquals("COT-", defaults.getQuotePrefix());
        assertEquals("REC-", defaults.getReceiptPrefix());
        assertTrue(defaults.getShowContact());
        assertEquals(0, defaults.getEnabledReceiptTypesCount(), "empty: all");
        assertTrue(defaults.getCollectionReminders());
        assertTrue(defaults.getBankReconciliation());
        assertEquals("es-DO", defaults.getLanguage());

        call(owner, client::updateCompanySettings, settingsRequest(company.getId(), 0)
            .setDocuments(DocumentSettings.newBuilder().setInvoiceDisplayName("Ferretería Sol").setInvoiceFooter("Gracias")
                .setQuotePrefix("COT-").setReceiptPrefix("RI-").setEmailInvoiceOnIssue(true)).build());
        var saved = call(cashier, sender, get);
        assertEquals("Ferretería Sol", saved.getDisplayName());
        assertTrue(saved.getEmailInvoiceOnIssue());
        assertEquals("Gracias", saved.getInvoiceFooter());
        assertEquals("RI-", saved.getReceiptPrefix());
        assertFalse(saved.getShowContact());
        assertEquals(List.of("B01", "B02"), saved.getEnabledReceiptTypesList());
        assertTrue(call(owner, client::getCompanySettings, GetCompanySettingsRequest.newBuilder()
            .setCompanyId(company.getId()).build()).getDocuments().getEmailInvoiceOnIssue());

        assertEquals(Status.Code.PERMISSION_DENIED, failure(stranger, sender, get).getCode());
    }

    private Rpc<CheckPermissionsRequest, CheckPermissionsResponse> checkPermissions() {
        return client::checkPermissions;
    }

    private record TestUser(UUID id, String token) {}

    private TestUser user(String name) {
        var id = UUID.randomUUID();
        var token = name + "-" + id;
        users.put(token, UserResponse.newBuilder().setId(id.toString()).setEmail(token + "@example.com")
            .setFirstName(name).setLastName("Pérez")
            .setEmailVerified(true).setStatus(UserStatus.ACTIVE).build());
        return new TestUser(id, token);
    }

    private Company companyOwnedBy(TestUser owner) {
        var company = companies.saveAndFlush(new Company("Comercial del Caribe", "Comercial del Caribe SRL", "123456789",
            CompanyType.PERSONA_JURIDICA, EconomicActivity.SERVICIOS, "contacto@example.com", "DO", "Santo Domingo",
            "Santo Domingo Este", "DOP", "Calle principal 1", owner.id));
        memberships.saveAndFlush(new CompanyMembership(company, owner.id, com.sanigest.company.enums.permission.CompanyRole.OWNER));
        return company;
    }

    private <Q, R> R call(TestUser user, Rpc<Q, R> call, Q request) throws Exception {
        return send("Bearer " + user.token, call, request).get(30, TimeUnit.SECONDS);
    }

    private <Q, R> Status failure(TestUser user, Rpc<Q, R> call, Q request) {
        return failure("Bearer " + user.token, call, request);
    }

    private <Q, R> Status failure(String authorization, Rpc<Q, R> call, Q request) {
        var error = assertThrows(ExecutionException.class,
            () -> send(authorization, call, request).get(30, TimeUnit.SECONDS));
        return Status.fromThrowable(error.getCause());
    }

    private <Q, R> CompletableFuture<R> send(String authorization, Rpc<Q, R> call, Q request) {
        var result = new CompletableFuture<R>();
        call.invoke(request, authorization, new StreamObserver<>() {
            @Override public void onNext(R value) { result.complete(value); }
            @Override public void onError(Throwable throwable) { result.completeExceptionally(throwable); }
            @Override public void onCompleted() { }
        });
        return result;
    }

    private JwtDecoder decoder() {
        var decoder = mock(JwtDecoder.class);
        when(decoder.decode(org.mockito.ArgumentMatchers.anyString())).thenAnswer(invocation -> {
            String token = invocation.getArgument(0);
            if (!users.containsKey(token)) throw new BadJwtException("invalid");
            return Jwt.withTokenValue(token).header("alg", "none").issuer("http://localhost:8080/realms/sanigest")
                .subject("kc-" + token).claim("email", users.get(token).getEmail()).claim("email_verified", true)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        });
        return decoder;
    }

    private ServerServiceDefinition fakeUserService() {
        var authorization = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
        var service = new UserServiceGrpc.UserServiceImplBase() {
            @Override
            public void getCurrentUser(GetCurrentUserRequest request, StreamObserver<UserResponse> observer) {
                var user = users.get(CURRENT_AUTHORIZATION.get().substring("Bearer ".length()));
                if (user == null) {
                    observer.onError(Status.UNAUTHENTICATED.asRuntimeException());
                    return;
                }
                observer.onNext(user);
                observer.onCompleted();
            }

            @Override
            public void getUserProfiles(GetUserProfilesRequest request,
                    StreamObserver<GetUserProfilesResponse> observer) {
                if (profilesUnavailable) {
                    observer.onError(Status.UNAVAILABLE.asRuntimeException());
                    return;
                }
                String query = request.getQuery().toLowerCase(java.util.Locale.ROOT);
                var response = GetUserProfilesResponse.newBuilder();
                users.values().stream()
                    .filter(userResponse -> request.getUserIdsList().contains(userResponse.getId()))
                    .filter(userResponse -> (userResponse.getFirstName() + " " + userResponse.getLastName())
                        .toLowerCase(java.util.Locale.ROOT).contains(query)
                        || userResponse.getEmail().toLowerCase(java.util.Locale.ROOT).contains(query))
                    .forEach(userResponse -> response.addProfiles(UserProfile.newBuilder().setId(userResponse.getId())
                        .setFirstName(userResponse.getFirstName()).setLastName(userResponse.getLastName())
                        .setEmail(userResponse.getEmail())));
                observer.onNext(response.build());
                observer.onCompleted();
            }
        };
        ServerInterceptor capture = new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
                    ServerCallHandler<Q, R> next) {
                return Contexts.interceptCall(Context.current().withValue(CURRENT_AUTHORIZATION, headers.get(authorization)),
                    call, headers, next);
            }
        };
        return ServerInterceptors.intercept(service, capture);
    }

    private static final Context.Key<String> CURRENT_AUTHORIZATION = Context.key("test-authorization");
}
