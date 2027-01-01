package com.sanigest.company.grpc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.client.provider.SimulatedPaymentGateway;
import com.sanigest.company.config.SubscriptionConfig;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.entity.CompanySubscription;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.status.SubscriptionStatus;
import com.sanigest.company.enums.type.SubscriptionPlan;
import com.sanigest.company.messaging.outbox.SubscriptionNoticeOutbox;
import com.sanigest.company.repository.CompanySubscriptionRepository;
import com.sanigest.company.repository.PlatformRepository;
import com.sanigest.company.service.*;
import com.sanigest.company.support.MutableClock;
import com.sanigest.contract.company.v1.*;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.company.PlatformServiceClient;
import com.sanigest.outbox.config.OutboxAutoConfiguration;
import com.sanigest.security.grpc.GrpcAuthenticationInterceptor;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Platform panel over gRPC with a real PostgreSQL: who gets in, what they see and what is recorded. */
@Testcontainers
@DataJpaTest(properties = "company.subscription.gateway=simulated")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ImportAutoConfiguration(OutboxAutoConfiguration.class)
@Import({PlatformAdministrationService.class, PlatformRepository.class, CompanyActivityService.class,
    com.sanigest.company.repository.CompanyActivityRepository.class, SubscriptionConfig.class,
    SubscriptionService.class, SubscriptionBillingService.class, SubscriptionAccessService.class,
    SimulatedPaymentGateway.class,
    com.sanigest.company.service.CompanyModuleService.class,
    CompanyService.class, CompanyAuthorizationService.class, AuditService.class, SubscriptionNoticeOutbox.class,
    PlatformGrpcIntegrationTest.Beans.class})
@DirtiesContext
class PlatformGrpcIntegrationTest {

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
            return new MutableClock(START);
        }
    }

    private static final Instant START = Instant.parse("2026-03-10T15:00:00Z");
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID ACTOR = UUID.randomUUID();
    private static final Map<String, Object> ADMIN = Map.of("roles", List.of("PLATFORM_ADMIN"));
    private static int nextTaxId = 200_000_000;

    @Autowired private PlatformAdministrationService administration;
    @Autowired private PlatformRepository repository;
    @Autowired private CompanyService companies;
    @Autowired private SubscriptionBillingService billing;
    @Autowired private SubscriptionService subscriptions;
    @Autowired private CompanySubscriptionRepository subscriptionRows;
    @Autowired private com.sanigest.company.service.CompanyAuthorizationService authorization;
    @Autowired private CompanyActivityService activity;
    @Autowired private MutableClock clock;
    @Autowired private JdbcTemplate jdbc;

    private GrpcServer server;
    private GrpcClient channel;
    private PlatformServiceClient client;

    @BeforeEach
    void start() throws Exception {
        clock.set(START);
        for (var table : List.of("platform_accesses", "audit_events")) {
            jdbc.execute("ALTER TABLE " + table + " DISABLE TRIGGER USER");
            jdbc.execute("DELETE FROM " + table);
            jdbc.execute("ALTER TABLE " + table + " ENABLE TRIGGER USER");
        }
        for (var table : List.of("subscription_payments", "subscription_checkouts", "subscription_trials",
                "company_memberships", "companies")) {
            jdbc.execute("DELETE FROM " + table);
        }
        var resolver = mock(CurrentUserResolver.class);
        when(resolver.resolve()).thenReturn(new CurrentUserIdentity(ACTOR, "paula@sanigest.test", true));
        server = new GrpcServer(0, InsecureServerCredentials.create(), ServerInterceptors.intercept(
            new PlatformGrpcService(administration, resolver),
            new GrpcAuthenticationInterceptor(PlatformGrpcIntegrationTest::jwt)))
            .start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        client = new PlatformServiceClient(channel, Duration.ofSeconds(10));
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    /** The test's "token" says which claims it carries: {@code admin-otp}, {@code admin} or {@code owner-otp}. */
    private static Jwt jwt(String token) {
        var jwt = Jwt.withTokenValue(token).header("alg", "RS256").subject("s").issuer("http://keycloak.test");
        if (token.startsWith("admin")) jwt.claim("realm_access", ADMIN);
        if (token.endsWith("otp")) jwt.claim("amr", List.of("pwd", "otp"));
        return jwt.build();
    }

    @Test
    void onlyThePlatformRoleWithTheSecondFactorGetsInAndADenialLeavesNoData() {
        long id = company("Comercial Uno");
        var open = OpenPlatformCompanyRequest.newBuilder().setCompanyId(id).setReason("Revisar un cobro").build();
        for (var token : List.of("owner-otp", "admin")) {
            assertEquals(Status.Code.PERMISSION_DENIED,
                failure(token, client::getPlatformSummary, GetPlatformSummaryRequest.getDefaultInstance()).getCode());
            assertEquals(Status.Code.PERMISSION_DENIED,
                failure(token, client::listPlatformCompanies, ListPlatformCompaniesRequest.getDefaultInstance()).getCode());
            assertEquals(Status.Code.PERMISSION_DENIED, failure(token, client::openPlatformCompany, open).getCode());
            assertEquals(Status.Code.PERMISSION_DENIED,
                failure(token, client::setComplimentaryPlan, complimentary(id, true)).getCode());
            assertEquals(Status.Code.PERMISSION_DENIED,
                failure(token, client::extendTrial, trialUntil(id, "2026-05-01")).getCode());
            assertEquals(Status.Code.PERMISSION_DENIED,
                failure(token, client::setCompanySuspension, suspension(id, true)).getCode());
            assertEquals(Status.Code.PERMISSION_DENIED,
                failure(token, client::listPlatformPayments, ListPlatformPaymentsRequest.getDefaultInstance()).getCode());
            assertEquals(Status.Code.PERMISSION_DENIED,
                failure(token, client::listPlatformAccesses, ListPlatformAccessesRequest.getDefaultInstance()).getCode());
        }
        assertEquals(0, accesses());
        assertEquals(id, call(client::openPlatformCompany, open).getCompany().getCompanyId());
    }

    @Test
    void openingACompanyAlwaysLeavesWhoWhenAndWhy() {
        long id = company("Comercial Uno");
        pay(id, "BASIC", "DECLINED");
        var request = OpenPlatformCompanyRequest.newBuilder().setCompanyId(id).setReason("  Revisar un cobro ").build();

        var detail = call(client::openPlatformCompany, request);
        call(client::openPlatformCompany, request);

        assertEquals("Comercial Uno SRL", detail.getLegalName());
        assertEquals(1, detail.getPaymentsCount());
        assertFalse(detail.getPayments(0).getApproved());
        var log = call(client::listPlatformAccesses, ListPlatformAccessesRequest.getDefaultInstance());
        var opened = log.getAccessesList().stream()
            .filter(platformAccess -> platformAccess.getAction().equals("COMPANY_OPENED")).toList();
        assertEquals(2, opened.size(), "Each opening is recorded, even for the same company");
        assertEquals("paula@sanigest.test", opened.getFirst().getActorEmail());
        assertEquals("Comercial Uno", opened.getFirst().getCompanyName());
        assertEquals("Revisar un cobro", opened.getFirst().getReason());
        assertEquals(START.getEpochSecond(), opened.getFirst().getOccurredAt().getSeconds());
    }

    @Test
    void withoutAReasonOrACompanyNothingIsShown() {
        long id = company("Comercial Uno");
        for (var reason : List.of("", "    x    ", "x".repeat(201))) {
            assertEquals(Status.Code.INVALID_ARGUMENT, failure("admin-otp", client::openPlatformCompany,
                OpenPlatformCompanyRequest.newBuilder().setCompanyId(id).setReason(reason).build()).getCode());
        }
        assertEquals(Status.Code.NOT_FOUND, failure("admin-otp", client::openPlatformCompany,
            OpenPlatformCompanyRequest.newBuilder().setCompanyId(id + 1000).setReason("Revisar un cobro").build()).getCode());
        assertEquals(0, accesses());
    }

    @Test
    void generalViewsAreLoggedOncePerHourAndTheLogCannotBeChanged() {
        var request = ListPlatformCompaniesRequest.getDefaultInstance();
        call(client::listPlatformCompanies, request);
        call(client::listPlatformCompanies, request);
        assertEquals(1, accesses());
        clock.advance(Duration.ofMinutes(61));
        call(client::listPlatformCompanies, request);
        call(client::getPlatformSummary, GetPlatformSummaryRequest.getDefaultInstance());
        assertEquals(3, accesses());

        for (var sql : List.of("UPDATE platform_accesses SET reason = 'x'", "DELETE FROM platform_accesses",
                "TRUNCATE platform_accesses")) {
            assertThrows(DataAccessException.class, () -> jdbc.execute(sql), sql);
        }
        assertEquals(3, accesses());
    }

    /** The status is calculated in SQL and in the entity: they must match for every combination of dates and flags. */
    @Test
    void theStatusMatchesTheOneTheCompanySees() {
        long id = company("Comercial Uno");
        for (boolean paid : new boolean[] {false, true}) {
            for (boolean autoRenew : new boolean[] {false, true}) {
                for (int failed : new int[] {0, 1}) {
                    for (int exception = 0; exception < 4; exception++) {
                        boolean complimentary = (exception & 1) != 0;
                        boolean suspended = (exception & 2) != 0;
                        jdbc.update("UPDATE company_subscriptions SET plan = 'BASIC', paid = ?, auto_renew = ?, failed_renewals = ?, "
                            + "complimentary = ?, suspended = ?, next_charge_at = NULL", paid, autoRenew, failed, complimentary, suspended);
                        var row = subscriptionRows.findById(id).orElseThrow();
                        for (Instant now : List.of(row.getPeriodEnd().minusSeconds(1), row.getPeriodEnd(),
                                row.getGraceUntil().minusSeconds(1), row.getGraceUntil())) {
                            clock.set(now);
                            var shown = onlyCompany(ListPlatformCompaniesRequest.getDefaultInstance());
                            String context = "paid=" + paid + ", autoRenew=" + autoRenew + ", failed=" + failed
                                + ", complimentary=" + complimentary + ", suspended=" + suspended + ", " + now;
                            assertEquals(row.status(now).name(), shown.getStatus(), context);
                            assertEquals(row.getPlan().name(), shown.getPlan(), context);
                            assertEquals(row.blockedAt().getEpochSecond(), shown.getBlockedAt().getSeconds(), context);
                            assertEquals(1, repository.countByStatus(now).get(row.status(now)), context);
                        }
                    }
                }
            }
        }
    }

    @Test
    void companiesAreSearchedAndFilteredWithTheirUsage() {
        long firstCompanyId = company("Comercial Uno");
        company("Ferretería 100%");
        pay(firstCompanyId, "BASIC", "APPROVED");
        subscriptions.useAssistantQuestion(firstCompanyId, OWNER);
        activity.recordUse(firstCompanyId);

        var found = onlyCompany(ListPlatformCompaniesRequest.newBuilder().setQuery("COMERCIAL uno").build());
        assertEquals(firstCompanyId, found.getCompanyId());
        assertEquals("BASIC", found.getPlan());
        assertEquals(1, found.getActiveUsers());
        assertEquals(3, found.getMaxUsers());
        assertEquals(1, found.getAssistantQuestions());
        assertEquals(START.getEpochSecond(), found.getLastActivity().getSeconds());

        String taxId = found.getTaxId();
        String dashed = taxId.substring(0, 1) + "-" + taxId.substring(1, 3) + "-" + taxId.substring(3);
        assertEquals(firstCompanyId, onlyCompany(ListPlatformCompaniesRequest.newBuilder().setQuery(dashed).build())
            .getCompanyId());
        assertEquals("Ferretería 100%",
            onlyCompany(ListPlatformCompaniesRequest.newBuilder().setQuery("%").build()).getName(), "% is text, not a wildcard");
        assertFalse(onlyCompany(ListPlatformCompaniesRequest.newBuilder().setStatus("TRIAL").build()).hasLastActivity());
        assertEquals(firstCompanyId, onlyCompany(ListPlatformCompaniesRequest.newBuilder().setPlan("BASIC").build())
            .getCompanyId());

        var page = call(client::listPlatformCompanies, ListPlatformCompaniesRequest.newBuilder().setPage(1).setSize(1).build());
        assertEquals("Ferretería 100%", page.getCompanies(0).getName());
        assertEquals(2, page.getPage().getTotalPages());
        assertEquals(Status.Code.INVALID_ARGUMENT, failure("admin-otp", client::listPlatformCompanies,
            ListPlatformCompaniesRequest.newBuilder().setStatus("OTRO").build()).getCode());
    }

    @Test
    void situationsAndSummaryFollowTrialsRenewalsAndCancellations() {
        long pays = company("Paga");
        long cancels = company("Cancela");
        long fails = company("Falla");
        long leaves = company("Se va");
        pay(pays, "PRO", "APPROVED");
        pay(cancels, "BASIC", "APPROVED");
        billing.updateRenewal(cancels, OWNER, false, SubscriptionPlan.BASIC);
        // Changing the next plan with renewal already off is not another cancellation.
        billing.updateRenewal(cancels, OWNER, false, SubscriptionPlan.PRO);
        pay(fails, "BASIC", "APPROVED");
        jdbc.update("UPDATE company_subscriptions SET failed_renewals = 1 WHERE company_id = ?", fails);

        assertEquals(0, call(client::getPlatformSummary, GetPlatformSummaryRequest.getDefaultInstance()).getEndingTrials());
        clock.advance(Duration.ofDays(24));
        assertEquals(List.of("Se va"), names("TRIAL_ENDING"));
        assertEquals(List.of("Falla"), names("RENEWAL_FAILED"));
        assertEquals(List.of("Cancela"), names("CANCELLATION"));

        clock.advance(Duration.ofDays(10));
        long late = company("Nueva");
        var summary = call(client::getPlatformSummary, GetPlatformSummaryRequest.getDefaultInstance());
        var statuses = summary.getStatusesList().stream()
            .collect(Collectors.toMap(PlatformStatusCount::getStatus, PlatformStatusCount::getCompanies));
        assertEquals(Map.of("TRIAL", 1, "ACTIVE", 3, "PAST_DUE", 1, "READ_ONLY", 0, "CANCELED", 0, "SUSPENDED", 0), statuses);
        assertEquals("5000.00", summary.getExpectedMonthly(), "Pro (3500) plus Basic (1500); the cancelled one does not count");
        assertEquals(4, summary.getFinishedTrials());
        assertEquals(3, summary.getConvertedTrials());
        assertEquals(1, summary.getFailedRenewals());
        assertEquals(6, summary.getMonthsCount());
        assertEquals("2026-04", summary.getMonths(5).getMonth());
        assertEquals("0.00", summary.getMonths(5).getCollected());
        assertEquals("6500.00", summary.getMonths(4).getCollected());
        assertEquals(1, summary.getMonths(4).getCancellations());
        assertEquals(SubscriptionStatus.PAST_DUE, status(leaves));
        assertEquals(SubscriptionStatus.TRIAL, status(late));
    }

    @Test
    void aComplimentaryCompanyIsAlwaysProAndIsNeverChargedOrWarned() {
        long id = company("Mi empresa");
        pay(id, "BASIC", "APPROVED");

        var granted = call(client::setComplimentaryPlan, complimentary(id, true)).getCompany();
        call(client::setComplimentaryPlan, complimentary(id, true));

        assertTrue(granted.getComplimentary());
        assertEquals("PRO", granted.getPlan());
        assertEquals(15, granted.getMaxUsers());
        clock.advance(Duration.ofDays(400));
        billing.renewDue();
        billing.notifyDue();
        assertEquals(SubscriptionStatus.ACTIVE, status(id));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM subscription_payments", Integer.class));
        var seen = billing.get(id, OWNER);
        assertTrue(seen.complimentary());
        assertEquals(SubscriptionPlan.PRO, seen.plan());
        assertThrows(ServiceException.class, () -> billing.startCheckout(id, OWNER, SubscriptionPlan.PRO));
        assertThrows(ServiceException.class, () -> billing.updateRenewal(id, OWNER, true, SubscriptionPlan.PRO));
        assertEquals(List.of("Mi empresa"), names("COMPLIMENTARY"));
        assertEquals(List.of(), names("CANCELLATION"));
        assertEquals("0.00", call(client::getPlatformSummary, GetPlatformSummaryRequest.getDefaultInstance()).getExpectedMonthly());
        var log = call(client::listPlatformAccesses, ListPlatformAccessesRequest.getDefaultInstance()).getAccessesList()
            .stream().filter(platformAccess -> platformAccess.getAction().equals("COMPLIMENTARY_GRANTED")).toList();
        assertEquals(1, log.size(), "Repeating it neither changes nor records anything");
        assertEquals("Empresa propia", log.getFirst().getReason());
    }

    @Test
    void revokingReturnsWhatWasLeftOrGivesTheFullGraceToPay() {
        long trial = company("En prueba");
        long expired = company("Vencida");
        call(client::setComplimentaryPlan, complimentary(trial, true));
        call(client::setComplimentaryPlan, complimentary(expired, true));

        clock.advance(Duration.ofDays(10));
        call(client::setComplimentaryPlan, complimentary(trial, false));
        assertEquals(SubscriptionStatus.TRIAL, status(trial), "It had 20 days left");

        clock.advance(Duration.ofDays(100));
        call(client::setComplimentaryPlan, complimentary(expired, false));
        assertEquals(SubscriptionStatus.PAST_DUE, status(expired));
        clock.advance(Duration.ofDays(5));
        assertEquals(SubscriptionStatus.READ_ONLY, status(expired));
        pay(expired, "BASIC", "APPROVED");
        assertEquals(SubscriptionStatus.ACTIVE, status(expired));
    }

    @Test
    void aPaymentLeftOpenIsNotChargedAfterTheCompanyBecomesComplimentary() {
        long id = company("Mi empresa");
        var checkout = billing.startCheckout(id, OWNER, SubscriptionPlan.BASIC);
        call(client::setComplimentaryPlan, complimentary(id, true));
        assertThrows(ServiceException.class, () -> billing.confirmCheckout(id, OWNER, checkout.getId(), "APPROVED"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM subscription_payments", Integer.class));
    }

    @Test
    void complimentaryNeedsAReasonAndAnExistingCompany() {
        long id = company("Mi empresa");
        assertEquals(Status.Code.INVALID_ARGUMENT, failure("admin-otp", client::setComplimentaryPlan,
            complimentary(id, true).toBuilder().setReason("  x ").build()).getCode());
        assertEquals(Status.Code.NOT_FOUND,
            failure("admin-otp", client::setComplimentaryPlan, complimentary(id + 1000, true)).getCode());
        assertEquals(SubscriptionStatus.TRIAL, status(id));
        assertEquals(0, accesses());
    }

    private static SetComplimentaryPlanRequest complimentary(long id, boolean value) {
        return SetComplimentaryPlanRequest.newBuilder().setCompanyId(id).setComplimentary(value)
            .setReason(" Empresa propia ").build();
    }

    @Test
    void extendingTheTrialReachesTheEndOfThatDayAndRepeatingItChangesNothing() {
        long id = company("En prueba");
        var now = java.time.LocalDate.ofInstant(START, java.time.ZoneId.of("America/Santo_Domingo"));
        String day = now.plusDays(60).toString();

        var extended = call(client::extendTrial, trialUntil(id, day)).getCompany();
        call(client::extendTrial, trialUntil(id, day));

        assertEquals("TRIAL", extended.getStatus());
        assertFalse(extended.getPaid());
        assertEquals(Instant.parse(now.plusDays(61) + "T03:59:59Z").getEpochSecond(), extended.getPeriodEnd().getSeconds());
        assertEquals(1, logged("TRIAL_EXTENDED"));
        clock.advance(Duration.ofDays(59));
        assertEquals(SubscriptionStatus.TRIAL, status(id));

        clock.advance(Duration.ofDays(20));
        assertEquals(SubscriptionStatus.READ_ONLY, status(id));
        call(client::extendTrial, trialUntil(id, now.plusDays(100).toString()));
        assertEquals(SubscriptionStatus.TRIAL, status(id), "An expired trial can also be extended");
    }

    @Test
    void theTrialIsOnlyExtendedForwardAndNeverForPaidExemptOrSuspendedCompanies() {
        long id = company("En prueba");
        var now = java.time.LocalDate.ofInstant(START, java.time.ZoneId.of("America/Santo_Domingo"));
        for (var day : List.of("", "pronto", "2026-02-30", now.plusDays(10).toString(), now.plusDays(91).toString())) {
            assertEquals(Status.Code.INVALID_ARGUMENT,
                failure("admin-otp", client::extendTrial, trialUntil(id, day)).getCode(), day);
        }
        var valid = trialUntil(id, now.plusDays(90).toString());
        assertEquals(Status.Code.INVALID_ARGUMENT,
            failure("admin-otp", client::extendTrial, valid.toBuilder().setReason("x").build()).getCode());
        call(client::setCompanySuspension, suspension(id, true));
        assertEquals(Status.Code.ALREADY_EXISTS, failure("admin-otp", client::extendTrial, valid).getCode());
        call(client::setCompanySuspension, suspension(id, false));
        call(client::setComplimentaryPlan, complimentary(id, true));
        assertEquals(Status.Code.ALREADY_EXISTS, failure("admin-otp", client::extendTrial, valid).getCode());
        call(client::setComplimentaryPlan, complimentary(id, false));
        pay(id, "BASIC", "APPROVED");
        assertEquals(Status.Code.ALREADY_EXISTS, failure("admin-otp", client::extendTrial, valid).getCode());
        assertEquals(0, logged("TRIAL_EXTENDED"));
    }

    @Test
    void aSuspendedCompanyCanOnlyReadAndIsNeitherChargedNorWarned() {
        long id = company("Suspendida");
        pay(id, "BASIC", "APPROVED");
        var checkout = billing.startCheckout(id, OWNER, SubscriptionPlan.PRO);

        assertEquals("SUSPENDED", call(client::setCompanySuspension, suspension(id, true)).getCompany().getStatus());
        call(client::setCompanySuspension, suspension(id, true));

        assertEquals(1, logged("COMPANY_SUSPENDED"), "Repeating it neither changes nor records anything");
        var access = authorization.requirePermission(id, OWNER, CompanyPermission.COMPANY_READ);
        assertTrue(access.readOnly());
        assertFalse(access.can(CompanyPermission.COMPANY_SETTINGS_UPDATE));
        assertTrue(access.can(CompanyPermission.REPORTS_EXPORT));
        assertNull(billing.get(id, OWNER).upgradePrice());
        assertEquals("Uso indebido", billing.get(id, OWNER).suspensionReason(), "The company knows why");
        assertThrows(ServiceException.class, () -> billing.startCheckout(id, OWNER, SubscriptionPlan.PRO));
        assertThrows(ServiceException.class, () -> billing.confirmCheckout(id, OWNER, checkout.getId(), "APPROVED"));
        assertThrows(ServiceException.class, () -> billing.updateRenewal(id, OWNER, false, SubscriptionPlan.BASIC));
        assertEquals("0.00", call(client::getPlatformSummary, GetPlatformSummaryRequest.getDefaultInstance()).getExpectedMonthly());
        clock.advance(Duration.ofDays(400));
        billing.renewDue();
        billing.notifyDue();
        assertEquals(SubscriptionStatus.SUSPENDED, status(id));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM subscription_payments", Integer.class));
    }

    @Test
    void reactivatingReturnsWhatWasLeftOrGivesTheFullGraceWithoutASurpriseCharge() {
        long trial = company("En prueba");
        long paying = company("Paga");
        long exempt = company("Propia");
        pay(paying, "BASIC", "APPROVED");
        call(client::setComplimentaryPlan, complimentary(exempt, true));
        for (long id : List.of(trial, paying, exempt)) {
            call(client::setCompanySuspension, suspension(id, true));
            assertEquals(SubscriptionStatus.SUSPENDED, status(id));
        }
        clock.advance(Duration.ofDays(10));
        for (long id : List.of(trial, paying, exempt)) {
            call(client::setCompanySuspension, suspension(id, false));
        }
        assertEquals(SubscriptionStatus.TRIAL, status(trial));
        assertNull(billing.get(trial, OWNER).suspensionReason());
        assertEquals(SubscriptionStatus.ACTIVE, status(paying));
        assertTrue(subscriptionRows.findById(paying).orElseThrow().isAutoRenew(), "Its renewal stays as it was");
        assertEquals(SubscriptionStatus.ACTIVE, status(exempt));

        call(client::setCompanySuspension, suspension(paying, true));
        clock.advance(Duration.ofDays(400));
        call(client::setCompanySuspension, suspension(paying, false));
        billing.renewDue();
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM subscription_payments", Integer.class));
        assertEquals(SubscriptionStatus.PAST_DUE, status(paying));
        assertFalse(authorization.requirePermission(paying, OWNER, CompanyPermission.COMPANY_READ).readOnly());
        clock.advance(Duration.ofDays(5));
        assertEquals(SubscriptionStatus.READ_ONLY, status(paying));
        pay(paying, "BASIC", "APPROVED");
        assertEquals(SubscriptionStatus.ACTIVE, status(paying));
    }

    private static ExtendTrialRequest trialUntil(long id, String day) {
        return ExtendTrialRequest.newBuilder().setCompanyId(id).setEndsOn(day).setReason("Pidió más tiempo").build();
    }

    private static SetCompanySuspensionRequest suspension(long id, boolean value) {
        return SetCompanySuspensionRequest.newBuilder().setCompanyId(id).setSuspended(value).setReason("Uso indebido").build();
    }

    private int logged(String action) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM platform_accesses WHERE action = ?", Integer.class, action);
    }

    @Test
    void newCompaniesCountInTheMonthTheyRegistered() {
        long id = company("Comercial Uno");
        jdbc.update("UPDATE companies SET created_at = ? WHERE id = ?",
            java.time.LocalDateTime.ofInstant(Instant.parse("2026-02-15T12:00:00Z"), java.time.ZoneId.systemDefault()), id);
        var months = call(client::getPlatformSummary, GetPlatformSummaryRequest.getDefaultInstance()).getMonthsList();
        assertEquals("2025-10", months.getFirst().getMonth());
        assertEquals(List.of(0, 0, 0, 0, 1, 0), months.stream().map(PlatformMonth::getNewCompanies).toList());
    }

    @Test
    void paymentsAreFilteredByResultNewestFirst() {
        long id = company("Comercial Uno");
        pay(id, "BASIC", "DECLINED");
        clock.advance(Duration.ofMinutes(1));
        pay(id, "BASIC", "APPROVED");

        var all = call(client::listPlatformPayments, ListPlatformPaymentsRequest.getDefaultInstance());
        assertEquals(List.of(true, false),
            all.getPaymentsList().stream().map(platformPayment -> platformPayment.getPayment().getApproved()).toList());
        var declined = call(client::listPlatformPayments, ListPlatformPaymentsRequest.newBuilder().setResult("DECLINED").build());
        assertEquals(1, declined.getPage().getTotalElements());
        assertEquals("Comercial Uno", declined.getPayments(0).getCompanyName());
        assertFalse(declined.getPayments(0).getPayment().getDeclineReason().isEmpty());
        assertEquals(Status.Code.INVALID_ARGUMENT, failure("admin-otp", client::listPlatformPayments,
            ListPlatformPaymentsRequest.newBuilder().setResult("OTRO").build()).getCode());
    }

    @Test
    void activityIsWrittenAtMostOncePerIntervalAndNeverFails() {
        long id = company("Comercial Uno");
        activity.recordUse(id);
        clock.advance(Duration.ofMinutes(9));
        activity.recordUse(id);
        assertEquals(START.getEpochSecond(), lastUsed(id));
        clock.advance(Duration.ofMinutes(1));
        activity.recordUse(id);
        assertEquals(START.plusSeconds(600).getEpochSecond(), lastUsed(id));
        assertDoesNotThrow(() -> activity.recordUse(id + 1000), "A deleted company does not break the operation");
    }

    private long company(String name) {
        return companies.create(new com.sanigest.company.dtos.command.CreateCompanyCommand(name, name + " SRL",
            String.valueOf(nextTaxId++), com.sanigest.company.enums.type.CompanyType.PERSONA_JURIDICA,
            com.sanigest.company.enums.category.EconomicActivity.COMERCIO, "contacto@uno.test", "DO", "Santo Domingo", "Santo Domingo Este",
            "DOP", "Calle 1", java.util.Map.of()), OWNER).getId();
    }

    private void pay(long id, String plan, String result) {
        var checkout = billing.startCheckout(id, OWNER, SubscriptionPlan.valueOf(plan));
        billing.confirmCheckout(id, OWNER, checkout.getId(), result);
    }

    private SubscriptionStatus status(long id) {
        return subscriptionRows.findById(id)
            .map((CompanySubscription subscription) -> subscription.status(clock.instant())).orElseThrow();
    }

    private long lastUsed(long id) {
        return jdbc.queryForObject("SELECT EXTRACT(EPOCH FROM last_used_at)::bigint FROM company_activity WHERE company_id = ?",
            Long.class, id);
    }

    private int accesses() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM platform_accesses", Integer.class);
    }

    private PlatformCompany onlyCompany(ListPlatformCompaniesRequest request) {
        var response = call(client::listPlatformCompanies, request);
        assertEquals(1, response.getCompaniesCount(), request.toString());
        assertEquals(1, response.getPage().getTotalElements());
        return response.getCompanies(0);
    }

    private List<String> names(String situation) {
        return call(client::listPlatformCompanies, ListPlatformCompaniesRequest.newBuilder().setSituation(situation).build())
            .getCompaniesList().stream().map(PlatformCompany::getName).toList();
    }

    private interface Rpc<Q, R> {
        void invoke(Q request, String authorization, StreamObserver<R> observer);
    }

    private static <Q, R> R call(Rpc<Q, R> call, Q request) {
        try {
            return send("admin-otp", call, request).get(10, TimeUnit.SECONDS);
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private static <Q, R> Status failure(String token, Rpc<Q, R> call, Q request) {
        var error = assertThrows(ExecutionException.class, () -> send(token, call, request).get(10, TimeUnit.SECONDS));
        return assertInstanceOf(StatusRuntimeException.class, error.getCause()).getStatus();
    }

    private static <Q, R> CompletableFuture<R> send(String token, Rpc<Q, R> call, Q request) {
        var result = new CompletableFuture<R>();
        call.invoke(request, "Bearer " + token, new StreamObserver<>() {
            @Override public void onNext(R value) { result.complete(value); }
            @Override public void onError(Throwable error) { result.completeExceptionally(error); }
            @Override public void onCompleted() {}
        });
        return result;
    }
}
