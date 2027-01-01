package com.sanigest.company.grpc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.config.ClockConfig;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.type.CompanyType;
import com.sanigest.company.mappers.CompanyInvitationGrpcMapper;
import com.sanigest.company.metrics.InvitationAcceptanceMetrics;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.service.AcceptInvitationService;
import com.sanigest.company.service.CompanyAuthorizationService;
import com.sanigest.company.service.CompanyInvitationService;
import com.sanigest.company.service.CompanyService;
import com.sanigest.company.utils.facade.CompanyInvitationFacade;
import com.sanigest.contract.company.v1.AcceptInvitationRequest;
import com.sanigest.contract.company.v1.AcceptInvitationResponse;
import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.contract.company.v1.MembershipStatus;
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
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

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
 * AcceptInvitation end to end within Company Service, against a real PostgreSQL:
 * shared {@link CompanyServiceClient} → gRPC server with {@link GrpcAuthenticationInterceptor} →
 * {@link CompanyGrpcService} → {@link CompanyInvitationFacade} → real {@link CurrentUserResolver} (gRPC to a
 * simulated User Service with the original JWT) → {@link AcceptInvitationService}.
 * <p>
 * There is no Kafka, Notification Service or SMTP in this test: the acceptance does not depend on them (it only
 * records the closing event in the outbox, in its same transaction). The tokens are
 * synthetic and only exist in memory during the test.
 */
@Testcontainers
@DataJpaTest(properties = {
    com.sanigest.company.service.InvitationOutboxTestSupport.TEST_KEY_PROPERTY,
    com.sanigest.company.service.InvitationOutboxTestSupport.TEST_KEY_ID_PROPERTY
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
// The acceptance records in the outbox (same transaction) the invitation's closing: company.invitation.closed.
@ImportAutoConfiguration(OutboxAutoConfiguration.class)
@Import({AcceptInvitationService.class, com.sanigest.company.service.AuditService.class,
    CompanyAuthorizationService.class, com.sanigest.company.service.SubscriptionAccessService.class,
    InvitationTokenGenerator.class, ClockConfig.class, com.sanigest.company.config.InvitationConfig.class,
    com.sanigest.company.messaging.outbox.InvitationDeliveryOutbox.class,
    com.sanigest.company.security.ConfiguredInvitationEncryptionKeyProvider.class,
    com.sanigest.company.security.InvitationTokenEncryptionService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class AcceptInvitationGrpcIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    @SpringBootConfiguration
    @AutoConfigurationPackage(basePackageClasses = CompanyServiceApplication.class)
    static class JpaTestConfiguration {}

    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired private AcceptInvitationService acceptService;
    @Autowired private CompanyAuthorizationService authorization;
    @Autowired private InvitationTokenGenerator tokenGenerator;
    @Autowired private CompanyRepository companies;
    @Autowired private CompanyMembershipRepository memberships;
    @Autowired private CompanyInvitationRepository invitations;
    @Autowired private JdbcTemplate jdbc;

    /** Access token → profile that User Service returns for it. */
    private final Map<String, UserResponse> users = new ConcurrentHashMap<>();
    /** Access token → email of the {@code email} claim when it differs from the profile (outdated projection). */
    private final Map<String, String> tokenEmailOverride = new ConcurrentHashMap<>();
    private final AtomicReference<Status> userServiceFailure = new AtomicReference<>();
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
        var facade = new CompanyInvitationFacade(resolver, mock(CompanyInvitationService.class), acceptService,
            new InvitationAcceptanceMetrics(new SimpleMeterRegistry()));
        var grpc = new CompanyGrpcService(mock(CompanyService.class), validation.getValidator(), resolver, facade,
            new CompanyInvitationGrpcMapper(), org.mockito.Mockito.mock(com.sanigest.company.utils.facade.CompanyManagementFacade.class), new com.sanigest.company.mappers.CompanyManagementGrpcMapper());
        var companyServer = new GrpcServer(0, InsecureServerCredentials.create(),
            ServerInterceptors.intercept(grpc, new GrpcAuthenticationInterceptor(decoder()))).start();
        resources.add(companyServer);
        var companyChannel = new GrpcClient("localhost:" + companyServer.port(), InsecureChannelCredentials.create());
        resources.add(companyChannel);
        client = new CompanyServiceClient(companyChannel, Duration.ofSeconds(30));
    }

    @AfterEach
    void stopServers() throws Exception {
        for (int i = resources.size() - 1; i >= 0; i--) resources.get(i).close();
        validation.close();
        jdbc.execute("DROP TRIGGER IF EXISTS reject_update ON company_invitations");
        jdbc.execute("DROP FUNCTION IF EXISTS reject_update()");
    }

    // --- TC-01 ---

    @Test
    void tc01_acceptsAndCreatesActiveMembershipWithTheInvitationRole() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var recipient = user("accountant");
        var invitation = pendingInvitation(company, owner, recipient.email, CompanyRole.ACCOUNTANT);
        int eventsBefore = outboxCount();

        var response = accept(recipient.token, invitation.id, invitation.token);

        assertEquals(invitation.id.toString(), response.getInvitationId());
        assertEquals(company.getId(), response.getCompanyId());
        assertEquals(recipient.id.toString(), response.getUserId());
        assertEquals(com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_ACCOUNTANT, response.getRole());
        assertEquals(MembershipStatus.MEMBERSHIP_STATUS_ACTIVE, response.getMembershipStatus());
        assertEquals(InvitationStatus.INVITATION_STATUS_ACCEPTED, response.getInvitationStatus());

        var row = jdbc.queryForMap("SELECT * FROM company_invitations WHERE id = ?", invitation.id);
        assertEquals("ACCEPTED", row.get("status"));
        assertEquals(recipient.id, row.get("accepted_by"));
        Instant acceptedAt = ((java.sql.Timestamp) row.get("accepted_at")).toInstant();
        assertEquals(acceptedAt, toInstant(response.getAcceptedAt()));
        assertTrue(Duration.between(acceptedAt, Instant.now()).abs().toMinutes() < 5);

        var membership = jdbc.queryForMap("SELECT * FROM company_memberships WHERE company_id = ? AND user_id = ?",
            company.getId(), recipient.id);
        assertEquals(UUID.fromString(response.getMembershipId()), membership.get("id"));
        assertEquals("ACCOUNTANT", membership.get("role"));
        assertEquals("ACTIVE", membership.get("status"));

        // RBAC after the commit, according to the real role.
        assertTrue(authorization.hasPermission(company.getId(), recipient.id, CompanyPermission.COMPANY_READ));
        assertTrue(authorization.hasPermission(company.getId(), recipient.id, CompanyPermission.FINANCE_MANAGE));
        assertFalse(authorization.hasPermission(company.getId(), recipient.id, CompanyPermission.MEMBERS_INVITE));
        assertFalse(authorization.hasPermission(company.getId(), recipient.id, CompanyPermission.COMPANY_OWNERSHIP_TRANSFER));

        // The OWNER membership does not change and nothing is published.
        assertEquals("OWNER", roleOf(company, owner));
        assertEquals(eventsBefore + 1, outboxCount(), "Accepting only records the closure of the invitation");
        assertEquals("company.invitation.closed", jdbc.queryForObject(
            "SELECT event_type FROM outbox_events ORDER BY created_at DESC LIMIT 1", String.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type = "
            + "'company.invitation.closed' AND (payload::text LIKE '%@%' OR payload::text LIKE '%protectedToken%')",
            Integer.class), "The closure carries neither email nor token");
    }

    // --- TC-02 / TC-03 / nonexistent: same error, no effects ---

    @Test
    void tc02_tc03_wrongTokenWrongRecipientAndUnknownInvitationAreIndistinguishable() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var recipient = user("accountant");
        var intruder = user("another-user");
        var invitation = pendingInvitation(company, owner, recipient.email, CompanyRole.ACCOUNTANT);

        var wrongToken = failure(recipient.token, invitation.id, randomToken());
        var wrongRecipient = failure(intruder.token, invitation.id, invitation.token);
        var unknown = failure(recipient.token, UUID.randomUUID(), invitation.token);

        for (var status : List.of(wrongToken, wrongRecipient, unknown)) {
            assertEquals(Status.Code.PERMISSION_DENIED, status.getCode());
            assertEquals(wrongToken.getDescription(), status.getDescription());
            assertFalse(status.getDescription().contains(recipient.email), "It does not reveal the recipient");
            assertFalse(status.getDescription().contains("ACCOUNTANT"), "It does not reveal the role");
        }
        assertPending(invitation.id);
        assertEquals(1, membershipCount(company), "Only the OWNER");
        assertFalse(authorization.hasPermission(company.getId(), intruder.id, CompanyPermission.COMPANY_READ));
    }

    // --- Without a token (from "mis invitaciones"): the verified email authorizes ---

    @Test
    void withoutTokenOnlyTheVerifiedRecipientAcceptsAndReplayIsIdempotent() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var recipient = user("accountant");
        var intruder = user("another-user");
        var unverified = user("unverified", UserStatus.ACTIVE, false);
        var invitation = pendingInvitation(company, owner, recipient.email, CompanyRole.ACCOUNTANT);
        var forUnverified = pendingInvitation(company, owner, unverified.email, CompanyRole.VIEWER);

        var denied = failureRaw("Bearer " + intruder.token, requestWithoutToken(invitation.id));
        var unknown = failureRaw("Bearer " + recipient.token, requestWithoutToken(UUID.randomUUID()));
        assertEquals(Status.Code.PERMISSION_DENIED, denied.getCode());
        assertEquals(Status.Code.PERMISSION_DENIED, unknown.getCode());
        assertEquals(denied.getDescription(), unknown.getDescription(), "It does not reveal whether the invitation exists");
        assertEquals(Status.Code.PERMISSION_DENIED,
            failureRaw("Bearer " + unverified.token, requestWithoutToken(forUnverified.id)).getCode());
        assertPending(invitation.id);
        assertPending(forUnverified.id);

        var first = send("Bearer " + recipient.token, requestWithoutToken(invitation.id)).get(30, TimeUnit.SECONDS);
        var replay = send("Bearer " + recipient.token, requestWithoutToken(invitation.id)).get(30, TimeUnit.SECONDS);

        assertEquals("ACCEPTED", statusOf(invitation.id));
        assertEquals("ACCOUNTANT", roleOf(company, recipient));
        assertEquals(first, replay);
        assertEquals(2, membershipCount(company));
    }

    // --- TC-04 ---

    @Test
    void tc04_unverifiedInactiveOrStaleEmailIsRejected() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var unverified = user("unverified", UserStatus.ACTIVE, false);
        var suspended = user("suspended", UserStatus.SUSPENDED, true);
        var stale = user("stale");
        tokenEmailOverride.put(stale.token, "renamed-" + stale.email);

        for (var actor : List.of(unverified, suspended, stale)) {
            var invitation = pendingInvitation(company, owner, actor.email, CompanyRole.VIEWER);
            assertEquals(Status.Code.PERMISSION_DENIED, failure(actor.token, invitation.id, invitation.token).getCode(),
                actor.email);
            assertPending(invitation.id);
        }
        assertEquals(1, membershipCount(company));
    }

    @Test
    void missingOrInvalidJwtIsUnauthenticated() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var invitation = pendingInvitation(company, owner, "x@example.com", CompanyRole.VIEWER);
        var request = request(invitation.id, invitation.token);

        assertEquals(Status.Code.UNAUTHENTICATED, failureRaw("", request).getCode());
        assertEquals(Status.Code.UNAUTHENTICATED, failureRaw("Bearer invalid-token", request).getCode());
        assertPending(invitation.id);
    }

    @Test
    void profileNotProvisionedIsNotFoundAndNothingIsCreated() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var invitation = pendingInvitation(company, owner, "nuevo@example.com", CompanyRole.VIEWER);
        String token = "no-profile-" + UUID.randomUUID();
        users.put(token, UserResponse.getDefaultInstance()); // Valid JWT, without a profile (there is no Lazy Provisioning here)
        tokenEmailOverride.put(token, "nuevo@example.com");

        assertEquals(Status.Code.NOT_FOUND, failure(token, invitation.id, invitation.token).getCode());
        assertPending(invitation.id);
    }

    // --- TC-05 / TC-06 ---

    @Test
    void tc05_tc06_expiredOrRevokedInvitationsCreateNoMembership() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var recipient = user("accountant");
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);

        String expiredToken = randomToken();
        var expired = invitations.saveAndFlush(new CompanyInvitation(company, recipient.email, CompanyRole.VIEWER,
            tokenGenerator.hash(expiredToken), owner.id, now.minus(3, ChronoUnit.HOURS), now.minus(1, ChronoUnit.HOURS)));
        var expiredStatus = failure(recipient.token, expired.getId(), expiredToken);
        assertEquals(Status.Code.INVALID_ARGUMENT, expiredStatus.getCode());
        assertEquals("The invitation expired", expiredStatus.getDescription());
        assertPending(expired.getId());

        String revokedToken = randomToken();
        // Already saved as REVOKED: the partial unique index only applies to PENDING.
        var revoked = new CompanyInvitation(company, recipient.email, CompanyRole.VIEWER,
            tokenGenerator.hash(revokedToken), owner.id, now, now.plus(1, ChronoUnit.DAYS));
        revoked.markRevoked(owner.id, now);
        invitations.saveAndFlush(revoked);
        var revokedStatus = failure(recipient.token, revoked.getId(), revokedToken);
        assertEquals(Status.Code.INVALID_ARGUMENT, revokedStatus.getCode());
        assertEquals("The invitation was revoked", revokedStatus.getDescription());

        assertEquals(1, membershipCount(company));
    }

    // --- TC-07 / resilience TC-05 ---

    @Test
    void tc07_repeatedAcceptanceIsIdempotentWithoutNewEffects() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var recipient = user("accountant");
        var invitation = pendingInvitation(company, owner, recipient.email, CompanyRole.ACCOUNTANT);

        var first = accept(recipient.token, invitation.id, invitation.token); // the response "gets lost"
        var updatedAt = jdbc.queryForObject("SELECT updated_at FROM company_invitations WHERE id = ?", Object.class, invitation.id);
        var second = accept(recipient.token, invitation.id, invitation.token);

        assertEquals(first, second, "Same response: same membership and same acceptedAt");
        assertEquals(2, membershipCount(company));
        assertEquals(updatedAt, jdbc.queryForObject("SELECT updated_at FROM company_invitations WHERE id = ?", Object.class,
            invitation.id), "The repetition does not write");
    }

    @Test
    void replayAfterSuspensionReportsTheRealStatusAndDoesNotReactivate() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var recipient = user("accountant");
        var invitation = pendingInvitation(company, owner, recipient.email, CompanyRole.ACCOUNTANT);
        accept(recipient.token, invitation.id, invitation.token);
        jdbc.update("UPDATE company_memberships SET status = 'SUSPENDED' WHERE company_id = ? AND user_id = ?",
            company.getId(), recipient.id);

        var replay = accept(recipient.token, invitation.id, invitation.token);

        assertEquals(MembershipStatus.MEMBERSHIP_STATUS_SUSPENDED, replay.getMembershipStatus());
        assertEquals("SUSPENDED", jdbc.queryForObject(
            "SELECT status FROM company_memberships WHERE company_id = ? AND user_id = ?", String.class, company.getId(), recipient.id));
        assertFalse(authorization.hasPermission(company.getId(), recipient.id, CompanyPermission.COMPANY_READ));
    }

    // --- TC-08 ---

    @Test
    void tc08_concurrentAcceptancesProduceExactlyOneMembership() throws Exception {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var recipient = user("accountant");
        var invitation = pendingInvitation(company, owner, recipient.email, CompanyRole.ACCOUNTANT);
        int parallel = 8;
        ExecutorService executor = Executors.newFixedThreadPool(parallel);
        var start = new CountDownLatch(1);
        List<AcceptInvitationResponse> responses = new ArrayList<>();
        try {
            List<Future<AcceptInvitationResponse>> results = new ArrayList<>();
            for (int i = 0; i < parallel; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    return accept(recipient.token, invitation.id, invitation.token);
                }));
            }
            start.countDown();
            for (var result : results) responses.add(result.get(60, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }

        assertEquals(1, responses.stream().map(AcceptInvitationResponse::getMembershipId).distinct().count());
        assertEquals(1, responses.stream().map(response -> response.getAcceptedAt()).distinct().count());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM company_memberships WHERE company_id = ? AND user_id = ?",
            Integer.class, company.getId(), recipient.id));
        assertEquals("ACCEPTED", statusOf(invitation.id));
    }

    // --- TC-09 ---

    @Test
    void tc09_failureWhileUpdatingTheInvitationRollsBackTheMembership() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var recipient = user("accountant");
        var invitation = pendingInvitation(company, owner, recipient.email, CompanyRole.ACCOUNTANT);
        jdbc.execute("""
            CREATE OR REPLACE FUNCTION reject_update() RETURNS trigger AS $$
            BEGIN
                RAISE EXCEPTION 'update rejected by test';
            END $$ LANGUAGE plpgsql""");
        jdbc.execute("CREATE TRIGGER reject_update BEFORE UPDATE ON company_invitations FOR EACH ROW EXECUTE FUNCTION reject_update()");

        var error = failure(recipient.token, invitation.id, invitation.token);

        assertEquals(Status.Code.INTERNAL, error.getCode());
        assertEquals("Internal server error", error.getDescription(), "No SQL details");
        assertPending(invitation.id);
        assertEquals(1, membershipCount(company), "The inserted membership was rolled back");
    }

    // --- TC-10 ---

    @Test
    void tc10_suspendedOrExistingMembershipCannotBeBypassed() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var suspended = user("suspended-member");
        memberships.saveAndFlush(new CompanyMembership(company, suspended.id, CompanyRole.VIEWER));
        jdbc.update("UPDATE company_memberships SET status = 'SUSPENDED' WHERE user_id = ?", suspended.id);
        var active = user("active-member");
        memberships.saveAndFlush(new CompanyMembership(company, active.id, CompanyRole.VIEWER));

        var forSuspended = pendingInvitation(company, owner, suspended.email, CompanyRole.ADMIN);
        var forActive = pendingInvitation(company, owner, active.email, CompanyRole.ADMIN);

        assertEquals(Status.Code.PERMISSION_DENIED, failure(suspended.token, forSuspended.id, forSuspended.token).getCode());
        assertEquals(Status.Code.ALREADY_EXISTS, failure(active.token, forActive.id, forActive.token).getCode());

        assertEquals("SUSPENDED", jdbc.queryForObject("SELECT status FROM company_memberships WHERE user_id = ?", String.class, suspended.id));
        assertEquals("VIEWER", roleOf(company, suspended), "The role is not changed");
        assertEquals("VIEWER", roleOf(company, active), "There is no escalation through an invitation");
        assertPending(forSuspended.id);
        assertPending(forActive.id);
    }

    // --- Multiple companies ---

    @Test
    void existingUserJoinsASecondCompanyKeepingTheSameIdentityAndIsolation() throws Exception {
        var user = user("multi");
        var companyA = companyOwnedBy(user);
        var ownerB = user("owner-b");
        var companyB = companyOwnedBy(ownerB);
        var invitation = pendingInvitation(companyB, ownerB, user.email, CompanyRole.ACCOUNTANT);

        var response = accept(user.token, invitation.id, invitation.token);

        assertEquals(user.id.toString(), response.getUserId(), "The internal UUID does not change");
        assertEquals("OWNER", roleOf(companyA, user));
        assertEquals("ACCOUNTANT", roleOf(companyB, user));
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM company_memberships WHERE user_id = ?", Integer.class, user.id));
        assertTrue(authorization.hasPermission(companyA.getId(), user.id, CompanyPermission.MEMBERS_INVITE));
        assertFalse(authorization.hasPermission(companyB.getId(), user.id, CompanyPermission.MEMBERS_INVITE),
            "Permissions do not cross companies");
    }

    // --- Resilience TC-04 ---

    @Test
    void userServiceUnavailableLeavesTheInvitationUntouched() {
        var owner = user("owner");
        var company = companyOwnedBy(owner);
        var recipient = user("accountant");
        var invitation = pendingInvitation(company, owner, recipient.email, CompanyRole.ACCOUNTANT);
        userServiceFailure.set(Status.UNAVAILABLE);

        assertEquals(Status.Code.UNAVAILABLE, failure(recipient.token, invitation.id, invitation.token).getCode());
        userServiceFailure.set(Status.DEADLINE_EXCEEDED);
        assertEquals(Status.Code.DEADLINE_EXCEEDED, failure(recipient.token, invitation.id, invitation.token).getCode());

        assertPending(invitation.id);
        assertEquals(1, membershipCount(company));
    }

    // --- Utilities ---

    private record TestUser(UUID id, String token, String email) {}

    private record TestInvitation(UUID id, String token) {}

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

    private TestInvitation pendingInvitation(Company company, TestUser invitedBy, String email, CompanyRole role) {
        String token = randomToken();
        Instant now = Instant.now();
        var saved = invitations.saveAndFlush(new CompanyInvitation(company, email, role, tokenGenerator.hash(token),
            invitedBy.id, now, now.plus(1, ChronoUnit.DAYS)));
        return new TestInvitation(saved.getId(), token);
    }

    private static String randomToken() {
        byte[] bytes = new byte[InvitationTokenGenerator.TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static AcceptInvitationRequest request(UUID invitationId, String token) {
        return AcceptInvitationRequest.newBuilder().setInvitationId(invitationId.toString()).setToken(token).build();
    }

    private static AcceptInvitationRequest requestWithoutToken(UUID invitationId) {
        return AcceptInvitationRequest.newBuilder().setInvitationId(invitationId.toString()).build();
    }

    private AcceptInvitationResponse accept(String accessToken, UUID invitationId, String token) throws Exception {
        return send("Bearer " + accessToken, request(invitationId, token)).get(30, TimeUnit.SECONDS);
    }

    private Status failure(String accessToken, UUID invitationId, String token) {
        return failureRaw("Bearer " + accessToken, request(invitationId, token));
    }

    private Status failureRaw(String authorization, AcceptInvitationRequest request) {
        var error = assertThrows(ExecutionException.class, () -> send(authorization, request).get(30, TimeUnit.SECONDS));
        return Status.fromThrowable(error.getCause());
    }

    private CompletableFuture<AcceptInvitationResponse> send(String authorization, AcceptInvitationRequest request) {
        var result = new CompletableFuture<AcceptInvitationResponse>();
        client.acceptInvitation(request, authorization, new StreamObserver<>() {
            @Override public void onNext(AcceptInvitationResponse value) { result.complete(value); }
            @Override public void onError(Throwable throwable) { result.completeExceptionally(throwable); }
            @Override public void onCompleted() { }
        });
        return result;
    }

    private void assertPending(UUID invitationId) {
        assertEquals("PENDING", statusOf(invitationId));
        assertNull(jdbc.queryForObject("SELECT accepted_by FROM company_invitations WHERE id = ?", Object.class, invitationId));
    }

    private String statusOf(UUID invitationId) {
        return jdbc.queryForObject("SELECT status FROM company_invitations WHERE id = ?", String.class, invitationId);
    }

    private String roleOf(Company company, TestUser user) {
        return jdbc.queryForObject("SELECT role FROM company_memberships WHERE company_id = ? AND user_id = ?", String.class,
            company.getId(), user.id);
    }

    private int membershipCount(Company company) {
        return jdbc.queryForObject("SELECT count(*) FROM company_memberships WHERE company_id = ?", Integer.class, company.getId());
    }

    private int outboxCount() {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class);
    }

    private static Instant toInstant(com.google.protobuf.Timestamp timestamp) {
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }

    /** Simulated decoder: {@code email}/{@code email_verified} claims as Keycloak would issue them. */
    private JwtDecoder decoder() {
        var decoder = mock(JwtDecoder.class);
        when(decoder.decode(org.mockito.ArgumentMatchers.anyString())).thenAnswer(invocation -> {
            String token = invocation.getArgument(0);
            var user = users.get(token);
            if (user == null) throw new BadJwtException("invalid");
            return Jwt.withTokenValue(token).header("alg", "none").issuer("http://localhost:8080/realms/sanigest")
                .subject("kc-" + token).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60))
                .claim("email", tokenEmailOverride.getOrDefault(token, user.getEmail()))
                .claim("email_verified", user.getEmailVerified() || user.getEmail().isEmpty())
                .build();
        });
        return decoder;
    }

    private ServerServiceDefinition fakeUserService() {
        var authorization = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
        var service = new UserServiceGrpc.UserServiceImplBase() {
            @Override
            public void getCurrentUser(GetCurrentUserRequest request, StreamObserver<UserResponse> observer) {
                var failure = userServiceFailure.get();
                if (failure != null) {
                    observer.onError(failure.asRuntimeException());
                    return;
                }
                var user = users.get(CURRENT_AUTHORIZATION.get().substring("Bearer ".length()));
                if (user == null) {
                    observer.onError(Status.UNAUTHENTICATED.asRuntimeException());
                    return;
                }
                if (user.getId().isEmpty()) {
                    observer.onError(Status.NOT_FOUND.withDescription("User not found").asRuntimeException());
                    return;
                }
                if (!user.getEmailVerified()) {
                    observer.onError(Status.PERMISSION_DENIED.withDescription("The email address is not verified")
                        .asRuntimeException());
                    return;
                }
                observer.onNext(user);
                observer.onCompleted();
            }
        };
        ServerInterceptor capture = new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
                return Contexts.interceptCall(Context.current().withValue(CURRENT_AUTHORIZATION, headers.get(authorization)),
                    call, headers, next);
            }
        };
        return ServerInterceptors.intercept(service, capture);
    }

    private static final Context.Key<String> CURRENT_AUTHORIZATION = Context.key("test-authorization");
}
