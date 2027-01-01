package com.sanigest.company.service;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.client.provider.SimulatedPaymentGateway;
import com.sanigest.company.config.SubscriptionConfig;
import com.sanigest.company.dtos.command.CreateCompanyCommand;
import com.sanigest.company.dtos.view.CompanySettingsValues;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.entity.CompanySettings;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.SubscriptionStatus;
import com.sanigest.company.enums.type.CompanyType;
import com.sanigest.company.enums.type.SubscriptionPlan;
import com.sanigest.company.exceptions.CompanyAuthorizationErrors;
import com.sanigest.company.messaging.outbox.SubscriptionNoticeOutbox;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.repository.CompanySettingsRepository;
import com.sanigest.company.support.MutableClock;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.outbox.config.OutboxAutoConfiguration;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Full subscription cycle with a real PostgreSQL, the simulated gateway and a clock that moves forward. */
@Testcontainers
@DataJpaTest(properties = "company.subscription.gateway=simulated")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@ImportAutoConfiguration(OutboxAutoConfiguration.class)
@Import({CompanyService.class, CompanyModuleService.class, SubscriptionService.class, SubscriptionBillingService.class,
    SubscriptionAccessService.class,
    SubscriptionConfig.class, SimulatedPaymentGateway.class, CompanyAuthorizationService.class, CompanyQueryService.class,
    CompanySettingsService.class,
    AuditService.class, SubscriptionNoticeOutbox.class,
    com.sanigest.company.repository.MonthClosingRepository.class, SubscriptionIntegrationTest.Beans.class})
@DirtiesContext
class SubscriptionIntegrationTest {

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

    private static final Instant START = Instant.parse("2026-01-10T15:00:00Z");
    private static final UUID OWNER = UUID.randomUUID();
    private static int nextTaxId = 100_000_000;

    @Autowired private CompanyService companyService;
    @Autowired private SubscriptionBillingService billing;
    @Autowired private SubscriptionService service;
    @Autowired private CompanyAuthorizationService authorization;
    @Autowired private CompanyQueryService queries;
    @Autowired private CompanySettingsService settings;
    @Autowired private CompanySettingsRepository settingsRows;
    @Autowired private CompanyMembershipRepository memberships;
    @Autowired private CompanyRepository companies;
    @Autowired private MutableClock clock;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private SubscriptionAccessService access;
    @Autowired private org.springframework.transaction.support.TransactionTemplate transaction;

    @BeforeEach
    void reset() {
        clock.set(START);
        jdbc.execute("UPDATE company_subscriptions SET next_charge_at = NULL");
    }

    @Test
    void aNewCompanyGetsAProTrialThenGraceThenReadOnly() {
        long id = company();

        assertEquals(SubscriptionPlan.PRO, billing.get(id, OWNER).plan());
        assertEquals(SubscriptionStatus.TRIAL, status(id));
        clock.advance(Duration.ofDays(30));
        assertEquals(SubscriptionStatus.PAST_DUE, status(id));
        assertTrue(can(id, CompanyPermission.INVOICES_CREATE), "The grace period does not block");
        clock.advance(Duration.ofDays(5));
        assertEquals(SubscriptionStatus.READ_ONLY, status(id));

        assertFalse(can(id, CompanyPermission.INVOICES_CREATE));
        assertTrue(can(id, CompanyPermission.INVOICES_READ));
        assertTrue(can(id, CompanyPermission.REPORTS_EXPORT));
        assertTrue(can(id, CompanyPermission.SUBSCRIPTION_MANAGE));
        // An already issued invoice that the DGII rejected can be corrected and resent.
        assertTrue(can(id, CompanyPermission.INVOICES_RESEND));
        assertTrue(can(id, CompanyPermission.CUSTOMERS_UPDATE));
        var effective = queries.getMyPermissions(id, OWNER);
        assertTrue(effective.readOnly());
        assertFalse(effective.permissions().contains(CompanyPermission.CUSTOMERS_CREATE));
        var denied = assertThrows(ServiceException.class,
            () -> authorization.requirePermission(id, OWNER, CompanyPermission.COMPANY_SETTINGS_UPDATE));
        assertEquals(CompanyAuthorizationErrors.READ_ONLY, denied.getMessage());
    }

    @Test
    void automaticRemindersNeedThePlanAndAnActiveSubscription() {
        long id = company();
        var sender = settings.reminderSender(id).orElseThrow();
        assertEquals(companies.findById(id).orElseThrow().getName(), sender.displayName());

        jdbc.update("UPDATE company_subscriptions SET plan = 'BASIC' WHERE company_id = ?", id);
        assertTrue(settings.reminderSender(id).isEmpty());
        jdbc.update("UPDATE company_subscriptions SET plan = 'PRO' WHERE company_id = ?", id);
        clock.advance(Duration.ofDays(35));
        assertEquals(SubscriptionStatus.READ_ONLY, status(id));
        assertTrue(settings.reminderSender(id).isEmpty());
        assertThrows(ServiceException.class, () -> settings.reminderSender(-1L));
    }

    @Test
    void aTaxIdGetsASingleTrial() {
        long first = company("401007551");
        long second = company("401007551");

        assertEquals(SubscriptionStatus.TRIAL, status(first));
        assertEquals(SubscriptionStatus.READ_ONLY, status(second));
        pay(second, "APPROVED");
        assertTrue(can(second, CompanyPermission.INVOICES_CREATE));
    }

    @Test
    void payingDuringTheTrialKeepsTheRemainingDays() {
        long id = company();
        clock.advance(Duration.ofDays(10));

        assertTrue(pay(id, "APPROVED").approved());

        var view = billing.get(id, OWNER);
        assertEquals(SubscriptionStatus.ACTIVE, view.status());
        assertEquals(monthAfter(START.plus(Duration.ofDays(30))), view.periodEnd());
        assertEquals("4242", view.cardLast4());
        assertEquals(1, auditCount(id, "SUBSCRIPTION_ACTIVATED"));
    }

    @Test
    void payingUnblocksAReadOnlyCompanyFromToday() {
        long id = company();
        clock.advance(Duration.ofDays(60));
        assertFalse(can(id, CompanyPermission.INVOICES_CREATE));

        pay(id, "APPROVED");

        assertTrue(can(id, CompanyPermission.INVOICES_CREATE));
        assertEquals(monthAfter(clock.instant()), billing.get(id, OWNER).periodEnd());
    }

    @Test
    void aDeclinedCardChangesNothingAndTheSameCheckoutAcceptsAnother() {
        long id = company();
        var checkout = billing.startCheckout(id, OWNER, SubscriptionPlan.BASIC);

        var declined = billing.confirmCheckout(id, OWNER, checkout.getId(), "DECLINED");
        assertFalse(declined.approved());
        assertEquals("Fondos insuficientes", declined.declineReason());
        assertEquals(SubscriptionStatus.TRIAL, declined.subscription().status());

        assertTrue(billing.confirmCheckout(id, OWNER, checkout.getId(), "APPROVED").approved());
        assertEquals(SubscriptionPlan.BASIC, billing.get(id, OWNER).plan());
        assertEquals(2, billing.get(id, OWNER).payments().size());
    }

    @Test
    void confirmingTwiceEvenAtOnceChargesOnce() throws Exception {
        long id = company();
        var checkout = billing.startCheckout(id, OWNER, SubscriptionPlan.PRO);
        Callable<Boolean> confirm = () -> billing.confirmCheckout(id, OWNER, checkout.getId(), "APPROVED").approved();
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (var result : pool.invokeAll(List.of(confirm, confirm, confirm, confirm))) assertTrue(result.get());
        }
        assertEquals(1, billing.get(id, OWNER).payments().size());
        assertEquals(monthAfter(START.plus(Duration.ofDays(30))), billing.get(id, OWNER).periodEnd());
    }

    @Test
    void renewsAutomaticallyWithTheChosenPlanAndKeepsTheDate() {
        long id = company();
        pay(id, "APPROVED");
        var firstEnd = billing.get(id, OWNER).periodEnd();
        billing.updateRenewal(id, OWNER, true, SubscriptionPlan.BASIC);
        assertEquals(SubscriptionPlan.PRO, billing.get(id, OWNER).plan(), "The change waits for the renewal");

        clock.set(firstEnd.plus(Duration.ofMinutes(3)));
        assertEquals(SubscriptionStatus.ACTIVE, status(id));
        billing.renewDue();
        billing.renewDue();

        var view = billing.get(id, OWNER);
        assertEquals(SubscriptionPlan.BASIC, view.plan());
        assertEquals(monthAfter(firstEnd), view.periodEnd());
        assertEquals(2, view.payments().size());
    }

    @Test
    void aFailedRenewalRetriesDuringTheGraceAndThenBlocks() {
        long id = company();
        pay(id, "RENEWAL_FAILS");
        clock.set(billing.get(id, OWNER).periodEnd());

        billing.renewDue();
        assertEquals(SubscriptionStatus.PAST_DUE, status(id));
        billing.renewDue();
        assertEquals(1, declined(id), "It does not retry before the interval");
        for (int day = 0; day < 8; day++) {
            clock.advance(Duration.ofDays(1));
            billing.renewDue();
        }
        assertEquals(5, declined(id));
        assertEquals(SubscriptionStatus.READ_ONLY, status(id));

        pay(id, "APPROVED");
        assertEquals(SubscriptionStatus.ACTIVE, status(id));
    }

    @Test
    void cancelingKeepsThePaidPeriodAndCanBeUndone() {
        long id = company();
        pay(id, "APPROVED");
        var end = billing.get(id, OWNER).periodEnd();

        assertFalse(billing.updateRenewal(id, OWNER, false, SubscriptionPlan.PRO).autoRenew());
        assertEquals(SubscriptionStatus.ACTIVE, status(id));
        assertTrue(billing.updateRenewal(id, OWNER, true, SubscriptionPlan.PRO).autoRenew());
        billing.updateRenewal(id, OWNER, false, SubscriptionPlan.PRO);

        clock.set(end);
        billing.renewDue();
        assertEquals(SubscriptionStatus.CANCELED, status(id));
        assertEquals(1, billing.get(id, OWNER).payments().size());
        assertFalse(can(id, CompanyPermission.INVOICES_CREATE));
        assertCode(ErrorCode.ALREADY_EXISTS, () -> billing.updateRenewal(id, OWNER, true, SubscriptionPlan.PRO));
    }

    @Test
    void onlyTheOwnerPaysAndOnlyForItsOwnCompany() {
        long id = company();
        UUID admin = UUID.randomUUID();
        UUID cashier = UUID.randomUUID();
        var company = companies.findById(id).orElseThrow();
        memberships.save(new CompanyMembership(company, admin, CompanyRole.ADMIN));
        memberships.save(new CompanyMembership(company, cashier, CompanyRole.CASHIER));

        assertEquals(SubscriptionStatus.TRIAL, billing.get(id, admin).status());
        assertCode(ErrorCode.PERMISSION_DENIED, () -> billing.startCheckout(id, admin, SubscriptionPlan.PRO));
        assertCode(ErrorCode.PERMISSION_DENIED, () -> billing.get(id, cashier));

        var checkout = billing.startCheckout(id, OWNER, SubscriptionPlan.PRO);
        long other = company();
        assertCode(ErrorCode.NOT_FOUND, () -> billing.confirmCheckout(other, OWNER, checkout.getId(), "APPROVED"));
        clock.advance(Duration.ofMinutes(30));
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> billing.confirmCheckout(id, OWNER, checkout.getId(), "APPROVED"));
    }

    @Test
    void anActiveSubscriptionCannotBePaidAgain() {
        long id = company();
        pay(id, "APPROVED");
        assertCode(ErrorCode.ALREADY_EXISTS, () -> billing.startCheckout(id, OWNER, SubscriptionPlan.BASIC));
    }

    @Test
    void basicLimitsUsersAndInsightsButKeepsWhatWasAlreadyThere() {
        long id = company();
        var company = companies.findById(id).orElseThrow();
        for (int i = 0; i < 4; i++) {
            memberships.save(new CompanyMembership(company, UUID.randomUUID(), CompanyRole.CASHIER));
        }
        assertTrue(can(id, CompanyPermission.INSIGHTS_READ), "The trial is of the Pro plan");
        seat(id);

        pay(id, SubscriptionPlan.BASIC);

        assertFalse(can(id, CompanyPermission.INSIGHTS_READ));
        assertTrue(can(id, CompanyPermission.REPORTS_READ));
        assertTrue(can(id, CompanyPermission.REPORTS_EXPORT));
        assertEquals(300, queries.checkPermissions(id, OWNER, List.of(CompanyPermission.COMPANY_READ)).invoicesPerMonth());
        assertEquals(5, billing.get(id, OWNER).activeUsers(), "Downgrading the plan expels nobody");
        assertCode(ErrorCode.RESOURCE_EXHAUSTED, () -> seat(id));
    }

    @Test
    void oneAccountantDoesNotTakeASeat() {
        long id = company();
        var company = companies.findById(id).orElseThrow();
        pay(id, SubscriptionPlan.BASIC);
        memberships.save(new CompanyMembership(company, UUID.randomUUID(), CompanyRole.CASHIER));
        memberships.save(new CompanyMembership(company, UUID.randomUUID(), CompanyRole.ACCOUNTANT));

        assertEquals(2, billing.get(id, OWNER).activeUsers());
        seat(id);
        memberships.save(new CompanyMembership(company, UUID.randomUUID(), CompanyRole.CASHIER));
        assertCode(ErrorCode.RESOURCE_EXHAUSTED, () -> seat(id));
        // The second accountant does take up a seat, and so does the first one if they change role.
        assertCode(ErrorCode.RESOURCE_EXHAUSTED,
            () -> transaction.executeWithoutResult(transaction -> access.requireSeatToInvite(id,
                CompanyRole.ACCOUNTANT)));
        assertCode(ErrorCode.RESOURCE_EXHAUSTED, () -> transaction.executeWithoutResult(
            transaction -> access.requireSeatToChangeRole(id, CompanyRole.ACCOUNTANT, CompanyRole.ADMIN)));
        transaction.executeWithoutResult(transaction -> access.requireSeatToChangeRole(id, CompanyRole.CASHIER,
            CompanyRole.ADMIN));
    }

    @Test
    void aCompanyOverItsPlanCanStillInviteItsAccountant() {
        long id = company();
        var company = companies.findById(id).orElseThrow();
        for (int i = 0; i < 4; i++) {
            memberships.save(new CompanyMembership(company, UUID.randomUUID(), CompanyRole.CASHIER));
        }
        pay(id, SubscriptionPlan.BASIC);
        transaction.executeWithoutResult(transaction -> access.requireSeatToInvite(id, CompanyRole.ACCOUNTANT));
        assertCode(ErrorCode.RESOURCE_EXHAUSTED,
            () -> transaction.executeWithoutResult(transaction -> access.requireSeatToInvite(id, CompanyRole.CASHIER)));
    }

    @Test
    void upgradingChargesOnlyTheDifferenceForTheTimeLeftAndKeepsTheRenewalDate() {
        long id = company();
        clock.advance(Duration.ofDays(60));
        pay(id, SubscriptionPlan.BASIC);
        Instant start = clock.instant();
        Instant end = billing.get(id, OWNER).periodEnd();
        clock.set(start.plus(Duration.between(start, end).dividedBy(2)));
        assertEquals(new java.math.BigDecimal("1000.00"), billing.get(id, OWNER).upgradePrice());

        var first = billing.startCheckout(id, OWNER, SubscriptionPlan.PRO);
        var second = billing.startCheckout(id, OWNER, SubscriptionPlan.PRO);
        assertEquals(new java.math.BigDecimal("1000.00"), first.getAmount());
        assertFalse(billing.confirmCheckout(id, OWNER, first.getId(), "DECLINED").approved());
        assertEquals(SubscriptionPlan.BASIC, billing.get(id, OWNER).plan());
        assertTrue(billing.confirmCheckout(id, OWNER, first.getId(), "APPROVED").approved());

        var view = billing.get(id, OWNER);
        assertEquals(SubscriptionPlan.PRO, view.plan());
        assertEquals(SubscriptionPlan.PRO, view.nextPlan());
        assertEquals(end, view.periodEnd());
        assertNull(view.upgradePrice());
        assertTrue(can(id, CompanyPermission.INSIGHTS_READ));
        assertCode(ErrorCode.ALREADY_EXISTS, () -> billing.confirmCheckout(id, OWNER, second.getId(), "APPROVED"));

        clock.set(end);
        billing.renewDue();
        assertEquals(new java.math.BigDecimal("3500.00"), billing.get(id, OWNER).payments().getFirst().getAmount());
    }

    @Test
    void anUpgradeOpenedJustBeforeTheRenewalCannotPayForTheNextMonth() {
        long id = company();
        clock.advance(Duration.ofDays(60));
        pay(id, SubscriptionPlan.BASIC);
        Instant end = billing.get(id, OWNER).periodEnd();
        clock.set(end.minus(Duration.ofMinutes(5)));
        var checkout = billing.startCheckout(id, OWNER, SubscriptionPlan.PRO);

        clock.set(end.plusSeconds(1));
        billing.renewDue();

        assertCode(ErrorCode.INVALID_ARGUMENT, () -> billing.confirmCheckout(id, OWNER, checkout.getId(), "APPROVED"));
        assertEquals(SubscriptionPlan.BASIC, billing.get(id, OWNER).plan());
    }

    @Test
    void assistantQuestionsAreCountedPerMonthAndReturnedWhenUnanswered() {
        long id = company();
        pay(id, SubscriptionPlan.BASIC);
        for (int i = 0; i < 30; i++) billing.useAssistantQuestion(id, OWNER);
        assertCode(ErrorCode.RESOURCE_EXHAUSTED, () -> billing.useAssistantQuestion(id, OWNER));
        assertEquals(30, billing.get(id, OWNER).assistantQuestions());

        billing.returnAssistantQuestion(id, OWNER);
        billing.useAssistantQuestion(id, OWNER);
        assertCode(ErrorCode.PERMISSION_DENIED, () -> billing.useAssistantQuestion(id, UUID.randomUUID()));

        clock.set(Instant.parse("2026-02-01T04:00:00Z"));
        billing.useAssistantQuestion(id, OWNER);
        assertEquals(1, billing.get(id, OWNER).assistantQuestions());

        long expired = company();
        clock.advance(Duration.ofDays(60));
        assertCode(ErrorCode.RESOURCE_EXHAUSTED, () -> billing.useAssistantQuestion(expired, OWNER));
    }

    @Test
    void companiesFromBeforeSubscriptionsGetATrialOnce() {
        long id = company("131000001");
        jdbc.update("DELETE FROM company_subscriptions WHERE company_id = ?", id);
        assertTrue(can(id, CompanyPermission.INVOICES_CREATE), "Without a row yet it is not blocked");

        assertTrue(service.companiesWithoutSubscription().contains(id));
        service.backfillTrial(id);
        clock.advance(Duration.ofDays(1));
        service.backfillTrial(id);

        assertEquals(START.plus(Duration.ofDays(30)), billing.get(id, OWNER).periodEnd());
    }

    @Test
    void theTrialWarnsOnceBeforeEndingOnceWhenItEndsAndOnceWhenItBlocks() {
        long id = company();
        clock.advance(Duration.ofDays(27).minusSeconds(1));
        notifyTwice();
        assertEquals(List.of(), notices(id));

        clock.advance(Duration.ofSeconds(1));
        notifyTwice();
        assertEquals(List.of("TRIAL_ENDING"), notices(id));
        clock.advance(Duration.ofDays(3));
        notifyTwice();
        assertEquals(List.of("TRIAL_ENDING", "TRIAL_ENDED"), notices(id));
        clock.advance(Duration.ofDays(5));
        notifyTwice();
        assertEquals(List.of("TRIAL_ENDING", "TRIAL_ENDED", "READ_ONLY"), notices(id));

        var data = jdbc.queryForMap("SELECT topic, partition_key, payload #>> '{data,recipientEmail}' AS email, "
            + "payload #>> '{data,date}' AS date FROM outbox_events WHERE aggregate_type = 'COMPANY_SUBSCRIPTION' "
            + "AND aggregate_id = ? AND payload #>> '{data,kind}' = 'TRIAL_ENDED'", String.valueOf(id));
        assertEquals("company.subscription-notifications.v1", data.get("topic"));
        assertEquals(String.valueOf(id), data.get("partition_key"));
        assertEquals("contacto@example.com", data.get("email"));
        assertEquals(START.plus(Duration.ofDays(35)).toString(), data.get("date"));
    }

    @Test
    void aCompanyWritesToSaniGestAtMostOnceEveryTenMinutes() {
        long id = company();
        var ana = new com.sanigest.company.dtos.integration.CurrentUserIdentity(OWNER, "ana@example.com", true);
        assertThrows(ServiceException.class, () -> billing.contactSupport(id, ana, "   corto   "));
        assertThrows(ServiceException.class, () -> billing.contactSupport(id, ana, "x".repeat(1001)));
        assertThrows(ServiceException.class, () -> billing.contactSupport(id,
            new com.sanigest.company.dtos.integration.CurrentUserIdentity(java.util.UUID.randomUUID(), "otra@example.com", true),
            "No soy de esta empresa"));
        assertEquals(List.of(), notices(id));

        clock.advance(Duration.ofDays(40)); // In read-only it is also possible to write.
        billing.contactSupport(id, ana, " Hola:\r\n¿me ayudan?\t");
        clock.advance(Duration.ofMinutes(9));
        assertEquals(ErrorCode.RESOURCE_EXHAUSTED, assertThrows(ServiceException.class,
            () -> billing.contactSupport(id, ana, "Otro mensaje distinto")).getCode());
        clock.advance(Duration.ofMinutes(1));
        billing.contactSupport(id, ana, "Otro mensaje distinto");

        assertEquals(List.of("SUPPORT_REQUEST", "SUPPORT_REQUEST"), notices(id));
        var data = jdbc.queryForList("SELECT payload #>> '{data,recipientEmail}' AS email, payload #>> '{data,replyTo}' AS reply, "
            + "payload #>> '{data,message}' AS message FROM outbox_events WHERE aggregate_type = 'COMPANY_SUBSCRIPTION' "
            + "AND aggregate_id = ? ORDER BY created_at", String.valueOf(id)).getFirst();
        assertEquals("soporte@sanigest.local", data.get("email"));
        assertEquals("ana@example.com", data.get("reply"));
        assertEquals("Hola:\n¿me ayudan?", data.get("message"));
    }

    @Test
    void aLongExpiredCompanyAndOneWithoutTrialAreNotWarned() {
        long expired = company("401007552");
        long withoutTrial = company("401007552");
        notifyTwice();
        clock.advance(Duration.ofDays(36));
        notifyTwice();
        assertEquals(List.of(), notices(expired));
        assertEquals(List.of(), notices(withoutTrial));
    }

    @Test
    void everyChargeIsConfirmedAndOnlyTheFirstDeclinedRenewalIsWarned() {
        long id = company();
        var checkout = billing.startCheckout(id, OWNER, SubscriptionPlan.PRO);
        billing.confirmCheckout(id, OWNER, checkout.getId(), "DECLINED");
        assertEquals(List.of(), notices(id), "The rejection is already shown on screen");
        billing.confirmCheckout(id, OWNER, checkout.getId(), "RENEWAL_FAILS");
        billing.confirmCheckout(id, OWNER, checkout.getId(), "RENEWAL_FAILS");
        assertEquals(List.of("PAYMENT_APPROVED"), notices(id));

        clock.set(billing.get(id, OWNER).periodEnd());
        for (int day = 0; day < 6; day++) {
            billing.renewDue();
            notifyTwice();
            clock.advance(Duration.ofDays(1));
        }
        assertEquals(List.of("PAYMENT_APPROVED", "RENEWAL_DECLINED", "READ_ONLY"), notices(id));
        var declined = jdbc.queryForMap("SELECT payload #>> '{data,amount}' AS amount, payload #>> '{data,card}' AS card, "
            + "payload #>> '{data,language}' AS language, "
            + "payload #>> '{data,declineReason}' AS reason FROM outbox_events WHERE aggregate_type = 'COMPANY_SUBSCRIPTION' "
            + "AND aggregate_id = ? AND payload #>> '{data,kind}' = 'RENEWAL_DECLINED'", String.valueOf(id));
        assertEquals("es-DO", declined.get("language"), "no saved settings");
        assertEquals("3500.00", declined.get("amount"));
        assertEquals("Mastercard terminada en 0341", declined.get("card"));
        assertEquals("Fondos insuficientes", declined.get("reason"));

        pay(id, "APPROVED");
        clock.set(billing.get(id, OWNER).periodEnd());
        billing.renewDue();
        notifyTwice();
        assertEquals(List.of("PAYMENT_APPROVED", "RENEWAL_DECLINED", "READ_ONLY", "PAYMENT_APPROVED", "PAYMENT_APPROVED"),
            notices(id));
    }

    @Test
    void theNoticesAreInTheLanguageOfTheCompanySettings() {
        long id = company();
        var companySettingsValues = CompanySettingsValues.defaults("Empresa", "DO");
        settingsRows.saveAndFlush(CompanySettings.create(id, new CompanySettingsValues(
            new CompanySettingsValues.General("en-US", "America/Santo_Domingo", 1, 2), companySettingsValues.fiscal(),
            companySettingsValues.finance(), companySettingsValues.inventory(),
            companySettingsValues.documents()), OWNER));
        pay(id, "RENEWAL_FAILS");
        clock.set(billing.get(id, OWNER).periodEnd());
        billing.renewDue();
        var declined = jdbc.queryForMap("SELECT payload #>> '{data,language}' AS language, payload #>> '{data,card}' AS card, "
            + "payload #>> '{data,declineReason}' AS reason FROM outbox_events WHERE aggregate_type = 'COMPANY_SUBSCRIPTION' "
            + "AND aggregate_id = ? AND payload #>> '{data,kind}' = 'RENEWAL_DECLINED'", String.valueOf(id));
        assertEquals("en-US", declined.get("language"));
        assertEquals("Mastercard ending in 0341", declined.get("card"));
        assertEquals("Insufficient funds", declined.get("reason"));
    }

    @Test
    void aCanceledPlanWarnsBeforeItEndsAndAnActiveOneDoesNot() {
        long canceled = company();
        long active = company();
        pay(canceled, "APPROVED");
        pay(active, "APPROVED");
        billing.updateRenewal(canceled, OWNER, false, SubscriptionPlan.PRO);
        var end = billing.get(canceled, OWNER).periodEnd();

        clock.set(end.minus(Duration.ofDays(3)));
        notifyTwice();
        // Reactivating and canceling again does not repeat the notice.
        billing.updateRenewal(canceled, OWNER, true, SubscriptionPlan.PRO);
        billing.updateRenewal(canceled, OWNER, false, SubscriptionPlan.PRO);
        notifyTwice();
        assertEquals(List.of("PAYMENT_APPROVED", "PLAN_ENDING"), notices(canceled));
        clock.set(end);
        notifyTwice();
        assertEquals(List.of("PAYMENT_APPROVED", "PLAN_ENDING", "READ_ONLY"), notices(canceled));
        assertEquals(List.of("PAYMENT_APPROVED"), notices(active));
    }

    @Test
    void twoInstancesAtOnceSendASingleNotice() throws Exception {
        long id = company();
        clock.advance(Duration.ofDays(28));
        Callable<Void> send = () -> {
            service.sendDueNotice(id);
            return null;
        };
        try (var pool = Executors.newFixedThreadPool(4)) {
            for (var result : pool.invokeAll(List.of(send, send, send, send))) result.get();
        }
        assertEquals(List.of("TRIAL_ENDING"), notices(id));
    }

    private void notifyTwice() {
        billing.notifyDue();
        billing.notifyDue();
    }

    private List<String> notices(long id) {
        return jdbc.queryForList("SELECT payload #>> '{data,kind}' FROM outbox_events WHERE aggregate_type = "
            + "'COMPANY_SUBSCRIPTION' AND aggregate_id = ? ORDER BY created_at", String.class, String.valueOf(id));
    }

    private long company() {
        return company(String.valueOf(nextTaxId++));
    }

    private long company(String taxId) {
        return companyService.create(new CreateCompanyCommand("Acme", "Acme SRL", taxId, CompanyType.PERSONA_JURIDICA,
            EconomicActivity.SERVICIOS, "contacto@example.com", "DO", "Santo Domingo", "Santo Domingo Este", "DOP",
            "Calle principal 1", java.util.Map.of()), OWNER).getId();
    }

    private void pay(long id, SubscriptionPlan plan) {
        assertTrue(billing.confirmCheckout(id, OWNER, billing.startCheckout(id, OWNER, plan).getId(), "APPROVED").approved());
    }

    /** As when reactivating a member: it requires a free seat within a transaction. */
    private void seat(long id) {
        transaction.executeWithoutResult(status -> access.requireSeatToActivate(id, CompanyRole.CASHIER));
    }

    private com.sanigest.company.dtos.result.CheckoutResult pay(long id, String card) {
        var checkout = billing.startCheckout(id, OWNER, SubscriptionPlan.PRO);
        return billing.confirmCheckout(id, OWNER, checkout.getId(), card);
    }

    private SubscriptionStatus status(long id) {
        return billing.get(id, OWNER).status();
    }

    private boolean can(long id, CompanyPermission permission) {
        return queries.checkPermissions(id, OWNER, List.of(permission)).allowed();
    }

    private long declined(long id) {
        return billing.get(id, OWNER).payments().stream()
            .filter(subscriptionPayment -> !subscriptionPayment.isApproved()).count();
    }

    private int auditCount(long id, String action) {
        return jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE company_id = ? AND action = ?",
            Integer.class, id, action);
    }

    private static Instant monthAfter(Instant start) {
        return start.atZone(ZoneId.of("America/Santo_Domingo")).plusMonths(1).toInstant();
    }

    private static void assertCode(ErrorCode code, Executable call) {
        assertEquals(code, assertThrows(ServiceException.class, call).getCode());
    }
}
