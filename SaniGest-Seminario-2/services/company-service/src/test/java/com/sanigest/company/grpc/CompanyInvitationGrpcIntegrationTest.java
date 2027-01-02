package com.sanigest.company.grpc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.config.ClockConfig;
import com.sanigest.company.config.InvitationConfig;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.type.CompanyType;
import com.sanigest.company.mappers.CompanyInvitationGrpcMapper;
import com.sanigest.company.policy.CompanyRoleDelegationPolicy;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.security.ConfiguredInvitationEncryptionKeyProvider;
import com.sanigest.company.security.InvitationTokenEncryptionService;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.service.CompanyAuthorizationService;
import com.sanigest.company.service.CompanyInvitationService;
import com.sanigest.company.service.CompanyService;
import com.sanigest.company.service.InvitationOutboxTestSupport;
import com.sanigest.company.utils.facade.CompanyInvitationFacade;
import com.sanigest.contract.company.v1.CompanyInvitationResponse;
import com.sanigest.contract.company.v1.CreateInvitationRequest;
import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.contract.user.v1.GetCurrentUserRequest;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserServiceGrpc;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.grpc.user.UserServiceClient;
import com.sanigest.outbox.config.OutboxAutoConfiguration;
import com.sanigest.security.grpc.GrpcAuthenticationInterceptor;

import io.grpc.*;
import io.grpc.stub.StreamObserver;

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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
 * CreateInvitation end to end within Company Service, against a real PostgreSQL:
 * shared client {@link CompanyServiceClient} → gRPC server with {@link GrpcAuthenticationInterceptor} →
 * {@link CompanyGrpcService} → {@link CompanyInvitationFacade} → real {@link CurrentUserResolver}, which calls a
 * simulated User Service over gRPC with the original JWT → {@link CompanyInvitationService} (authorization,
 * delegation, Transactional Outbox). There is no Kafka: the response does not depend on it.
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
    ConfiguredInvitationEncryptionKeyProvider.class, InvitationTokenEncryptionService.class, CompanyService.class,
    com.sanigest.company.service.CompanyModuleService.class,
    com.sanigest.company.service.SubscriptionService.class, com.sanigest.company.messaging.outbox.SubscriptionNoticeOutbox.class,
    com.sanigest.company.config.SubscriptionConfig.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class CompanyInvitationGrpcIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    @Autowired private CompanyInvitationService invitationService;
    @Autowired private CompanyService companyService;
    @Autowired private CompanyRepository companies;
    @Autowired private CompanyMembershipRepository memberships;
    @Autowired private JdbcTemplate jdbc;

    /** Access token → user that User Service returns for it. */
    private final Map<String, UserResponse> users = new ConcurrentHashMap<>();
    private final List<String> tokensSeenByUserService = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<AutoCloseable> resources = new ArrayList<>();
    private ValidatorFactory validation;
    private CompanyServiceClient client;

    @BeforeEach
    void startServers() throws Exception {
        var userServer = new GrpcServer(0, InsecureServerCredentials.create(), fakeUserService()).start();
        resources.add(userServer);
        var userChannel = new GrpcClient("localhost:" + userServer.port(), InsecureChannelCredentials.create());
        resources.add(userChannel);
        var resolver = new CurrentUserResolver(new UserServiceClient(userChannel, Duration.ofSeconds(5)));

        validation = Validation.buildDefaultValidatorFactory();
        var grpc = new CompanyGrpcService(companyService, validation.getValidator(), resolver,
            new CompanyInvitationFacade(resolver, invitationService,
                mock(com.sanigest.company.service.AcceptInvitationService.class),
                new com.sanigest.company.metrics.InvitationAcceptanceMetrics(new io.micrometer.core.instrument.simple.SimpleMeterRegistry())), new CompanyInvitationGrpcMapper(), org.mockito.Mockito.mock(com.sanigest.company.utils.facade.CompanyManagementFacade.class), new com.sanigest.company.mappers.CompanyManagementGrpcMapper());
        var companyServer = new GrpcServer(0, InsecureServerCredentials.create(),
            ServerInterceptors.intercept(grpc, new GrpcAuthenticationInterceptor(decoder()))).start();
        resources.add(companyServer);
        var companyChannel = new GrpcClient("localhost:" + companyServer.port(), InsecureChannelCredentials.create());
        resources.add(companyChannel);
        client = new CompanyServiceClient(companyChannel, Duration.ofSeconds(10));
    }

    @AfterEach
    void stopServers() throws Exception {
        for (int i = resources.size() - 1; i >= 0; i--) resources.get(i).close();
        validation.close();
        jdbc.execute("DROP TRIGGER IF EXISTS reject_insert ON outbox_events");
        jdbc.execute("DROP FUNCTION IF EXISTS reject_insert()");
    }

    // --- TC-01 ---

    @Test
    void tc01_createsPendingInvitationAndOutboxEventWithTheInternalUserId() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);

        var response = call(owner.token, request(company.getId(), "  Accountant@Example.COM ",
            com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_ACCOUNTANT));

        assertEquals(company.getId(), response.getCompanyId());
        assertEquals("accountant@example.com", response.getEmail());
        assertEquals(com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_ACCOUNTANT, response.getRole());
        assertEquals(InvitationStatus.INVITATION_STATUS_PENDING, response.getStatus());
        assertEquals(owner.id.toString(), response.getInvitedBy());
        assertTrue(response.getExpiresAt().getSeconds() > response.getCreatedAt().getSeconds());

        var row = jdbc.queryForMap("SELECT * FROM company_invitations WHERE id = ?", UUID.fromString(response.getId()));
        assertEquals("PENDING", row.get("status"));
        assertEquals("ACCOUNTANT", row.get("role"));
        assertEquals("accountant@example.com", row.get("email"));
        assertEquals(owner.id, row.get("invited_by"));
        assertNotEquals("kc-" + owner.token, String.valueOf(row.get("invited_by")), "Never the Keycloak sub");

        var event = jdbc.queryForMap("SELECT status, event_type FROM outbox_events WHERE aggregate_id = ?", response.getId());
        assertEquals("PENDING", event.get("status"));
        assertEquals("company.invitation.created", event.get("event_type"));
        assertEquals(List.of("Bearer " + owner.token), tokensSeenByUserService, "The original JWT is propagated");

        // The recipient gets no membership and no user is created.
        assertEquals(1, membershipCount(company));
    }

    // --- TC-02 ---

    @Test
    void tc02_rejectsMissingOrInvalidJwtWithoutCreatingInvitations() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var request = request(company.getId(), "x@example.com", com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER);

        assertEquals(Status.Code.UNAUTHENTICATED, failure("", request).getCode());
        assertEquals(Status.Code.UNAUTHENTICATED, failure("Bearer", request).getCode());
        assertEquals(Status.Code.UNAUTHENTICATED, failureRaw("Bearer invalid-token", request).getCode());
        assertEquals(Status.Code.UNAUTHENTICATED, failureRaw("Basic b3duZXI6cHc=", request).getCode());

        assertEquals(0, invitationCount(company));
        assertTrue(tokensSeenByUserService.isEmpty(), "An invalid JWT does not reach User Service");
    }

    @Test
    void tc02b_inactiveOrUnverifiedUsersAreDenied() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var inactive = user("inactive", UserStatus.SUSPENDED, true);
        var unverified = user("unverified", UserStatus.ACTIVE, false);
        memberships.saveAndFlush(new CompanyMembership(company, inactive.id, CompanyRole.ADMIN));
        memberships.saveAndFlush(new CompanyMembership(company, unverified.id, CompanyRole.ADMIN));
        var request = request(company.getId(), "x@example.com", com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER);

        assertEquals(Status.Code.PERMISSION_DENIED, failure(inactive.token, request).getCode());
        assertEquals(Status.Code.PERMISSION_DENIED, failure(unverified.token, request).getCode());
        assertEquals(0, invitationCount(company));
    }

    // --- TC-03 ---

    @Test
    void tc03_permissionsDoNotCrossCompanies() throws Exception {
        var actor = user("actor");
        var companyA = companyOwnedBy(actor);
        var companyB = companyOwnedBy(user("other-owner"));
        memberships.saveAndFlush(new CompanyMembership(companyB, actor.id, CompanyRole.CASHIER));
        var companyC = companyOwnedBy(user("third-owner"));

        call(actor.token, request(companyA.getId(), "a@example.com", com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER));
        var inCompanyB = failure(actor.token,
            request(companyB.getId(), "b@example.com",
                com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER));
        var inCompanyC = failure(actor.token,
            request(companyC.getId(), "c@example.com",
                com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER));
        var missing = failure(actor.token, request(9_999_999L, "d@example.com", com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER));

        assertEquals(Status.Code.PERMISSION_DENIED, inCompanyB.getCode(), "CASHIER in B does not have MEMBERS_INVITE");
        assertEquals(Status.Code.PERMISSION_DENIED, inCompanyC.getCode(), "No membership in C");
        assertEquals(Status.Code.PERMISSION_DENIED, missing.getCode(), "It does not reveal whether the company exists");
        assertEquals(inCompanyC.getDescription(), missing.getDescription());
        assertEquals(1, invitationCount(companyA));
        assertEquals(0, invitationCount(companyB));
        assertEquals(0, invitationCount(companyC));
    }

    @Test
    void tc03b_suspendedMembershipCannotInvite() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var admin = user("admin");
        memberships.saveAndFlush(new CompanyMembership(company, admin.id, CompanyRole.ADMIN));
        jdbc.update("UPDATE company_memberships SET status = 'SUSPENDED' WHERE user_id = ?", admin.id);

        var error = failure(admin.token, request(company.getId(), "x@example.com",
            com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER));

        assertEquals(Status.Code.PERMISSION_DENIED, error.getCode());
        assertEquals(0, invitationCount(company));
    }

    // --- TC-04 ---

    @Test
    void tc04_appliesTheDelegationPolicy() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var admin = user("admin");
        memberships.saveAndFlush(new CompanyMembership(company, admin.id, CompanyRole.ADMIN));

        call(owner.token, request(company.getId(), "new-admin@example.com", com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_ADMIN));
        call(admin.token, request(company.getId(), "cashier@example.com", com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_CASHIER));
        var adminToAdmin = failure(admin.token, request(company.getId(), "peer@example.com",
            com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_ADMIN));
        var ownerToOwner = failure(owner.token, request(company.getId(), "owner2@example.com",
            com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_OWNER));
        var self = failure(owner.token, request(company.getId(), owner.email.toUpperCase(),
            com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER));

        assertEquals(Status.Code.PERMISSION_DENIED, adminToAdmin.getCode());
        assertEquals(Status.Code.INVALID_ARGUMENT, ownerToOwner.getCode());
        assertEquals(Status.Code.INVALID_ARGUMENT, self.getCode());
        assertEquals(2, invitationCount(company));
        assertEquals(2, eventCount(company));
    }

    // --- TC-05 ---

    @Test
    void tc05_outboxFailureLeavesNoInvitation() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        jdbc.execute("""
            CREATE OR REPLACE FUNCTION reject_insert() RETURNS trigger AS $$
            BEGIN
                RAISE EXCEPTION 'insert rejected by test';
            END $$ LANGUAGE plpgsql""");
        jdbc.execute("CREATE TRIGGER reject_insert BEFORE INSERT ON outbox_events FOR EACH ROW EXECUTE FUNCTION reject_insert()");

        var error = failure(owner.token, request(company.getId(), "x@example.com",
            com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER));

        assertEquals(Status.Code.INTERNAL, error.getCode());
        assertEquals("Internal server error", error.getDescription(), "No SQL details");
        assertEquals(0, invitationCount(company));
        assertEquals(0, eventCount(company));
    }

    // --- TC-06 ---

    @Test
    void tc06_concurrentRequestsCreateAtMostOnePendingInvitation() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        int parallel = 8;
        ExecutorService executor = Executors.newFixedThreadPool(parallel);
        var start = new CountDownLatch(1);
        try {
            List<Future<Status.Code>> results = new ArrayList<>();
            for (int i = 0; i < parallel; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    try {
                        call(owner.token, request(company.getId(), "carrera@example.com",
                            com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER));
                        return Status.Code.OK;
                    } catch (java.util.concurrent.ExecutionException exception) {
                        return Status.fromThrowable(exception.getCause()).getCode();
                    }
                }));
            }
            start.countDown();
            List<Status.Code> codes = new ArrayList<>();
            for (var result : results) codes.add(result.get(60, TimeUnit.SECONDS));

            assertEquals(1, codes.stream().filter(code -> code == Status.Code.OK).count(), codes.toString());
            assertTrue(codes.stream().allMatch(code -> code == Status.Code.OK || code == Status.Code.ALREADY_EXISTS),
                codes.toString());
        } finally {
            executor.shutdownNow();
        }
        assertEquals(1, invitationCount(company));
        assertEquals(1, eventCount(company));
        assertEquals(0, jdbc.queryForObject("""
            SELECT count(*) FROM outbox_events o WHERE o.aggregate_type = 'COMPANY_INVITATION'
              AND NOT EXISTS (SELECT 1 FROM company_invitations i WHERE i.id::text = o.aggregate_id)""", Integer.class));
    }

    @Test
    void retryAfterAnUnknownOutcomeGetsAConflictInsteadOfADuplicate() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var request = request(company.getId(), "reintento@example.com", com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER);

        call(owner.token, request); // the client "loses" this response
        var retry = failure(owner.token, request);

        assertEquals(Status.Code.ALREADY_EXISTS, retry.getCode());
        assertEquals(1, invitationCount(company));
    }

    // --- Utilities ---

    private record TestUser(UUID id, String token, String email) {}

    private TestUser user(String name) {
        return user(name, UserStatus.ACTIVE, true);
    }

    private TestUser user(String name, UserStatus status, boolean verified) {
        var id = UUID.randomUUID();
        var token = name + "-" + id;
        var email = name + "-" + id + "@example.com";
        users.put(token, UserResponse.newBuilder().setId(id.toString()).setEmail(email).setEmailVerified(verified)
            .setStatus(status).build());
        return new TestUser(id, token, email);
    }

    private Company companyOwnedBy(TestUser owner) {
        var company = companies.saveAndFlush(new Company("Comercial del Caribe", "Comercial del Caribe SRL", "123456789",
            CompanyType.PERSONA_JURIDICA, EconomicActivity.SERVICIOS, "contacto@example.com", "DO", "Santo Domingo",
            "Santo Domingo Este", "DOP", "Calle principal 1", owner.id));
        memberships.saveAndFlush(new CompanyMembership(company, owner.id, CompanyRole.OWNER));
        return company;
    }

    private static CreateInvitationRequest request(long companyId, String email,
            com.sanigest.contract.company.v1.CompanyRole role) {
        return CreateInvitationRequest.newBuilder().setCompanyId(companyId).setEmail(email).setRole(role).build();
    }

    private CompanyInvitationResponse call(String token, CreateInvitationRequest request) throws Exception {
        return send("Bearer " + token, request).get(30, TimeUnit.SECONDS);
    }

    private Status failure(String token, CreateInvitationRequest request) {
        return failureRaw("Bearer " + token, request);
    }

    private Status failureRaw(String authorization, CreateInvitationRequest request) {
        var error = assertThrows(java.util.concurrent.ExecutionException.class,
            () -> send(authorization, request).get(30, TimeUnit.SECONDS));
        return Status.fromThrowable(error.getCause());
    }

    private CompletableFuture<CompanyInvitationResponse> send(String authorization, CreateInvitationRequest request) {
        var result = new CompletableFuture<CompanyInvitationResponse>();
        client.createInvitation(request, authorization, new StreamObserver<>() {
            @Override public void onNext(CompanyInvitationResponse value) { result.complete(value); }
            @Override public void onError(Throwable throwable) { result.completeExceptionally(throwable); }
            @Override public void onCompleted() { }
        });
        return result;
    }

    private int invitationCount(Company company) {
        return jdbc.queryForObject("SELECT count(*) FROM company_invitations WHERE company_id = ?", Integer.class, company.getId());
    }

    private int eventCount(Company company) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE (payload->'data'->>'companyId')::bigint = ?",
            Integer.class, company.getId());
    }

    private int membershipCount(Company company) {
        return jdbc.queryForObject("SELECT count(*) FROM company_memberships WHERE company_id = ?", Integer.class, company.getId());
    }

    private JwtDecoder decoder() {
        var decoder = mock(JwtDecoder.class);
        when(decoder.decode(org.mockito.ArgumentMatchers.anyString())).thenAnswer(invocation -> {
            String token = invocation.getArgument(0);
            if (!users.containsKey(token)) throw new BadJwtException("invalid");
            return Jwt.withTokenValue(token).header("alg", "none").issuer("http://localhost:8080/realms/sanigest")
                .subject("kc-" + token).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        });
        return decoder;
    }

    private ServerServiceDefinition fakeUserService() {
        var authorization = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
        var service = new UserServiceGrpc.UserServiceImplBase() {
            @Override
            public void getCurrentUser(GetCurrentUserRequest request, StreamObserver<UserResponse> observer) {
                String token = CURRENT_AUTHORIZATION.get().substring("Bearer ".length());
                var user = users.get(token);
                if (user == null) {
                    observer.onError(Status.UNAUTHENTICATED.asRuntimeException());
                    return;
                }
                observer.onNext(user);
                observer.onCompleted();
            }
        };
        ServerInterceptor capture = new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
                String value = headers.get(authorization);
                tokensSeenByUserService.add(value);
                return Contexts.interceptCall(Context.current().withValue(CURRENT_AUTHORIZATION, value), call, headers, next);
            }
        };
        return ServerInterceptors.intercept(service, capture);
    }

    private static final Context.Key<String> CURRENT_AUTHORIZATION = Context.key("test-authorization");
}
