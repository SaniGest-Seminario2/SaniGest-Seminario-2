package com.sanigest.company.service;

import com.sanigest.company.config.properties.SubscriptionProperties;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.result.PaymentResult;
import com.sanigest.company.dtos.view.RenewalCharge;
import com.sanigest.company.dtos.view.SubscriptionView;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanySubscription;
import com.sanigest.company.entity.SubscriptionCheckout;
import com.sanigest.company.entity.SubscriptionPayment;
import com.sanigest.company.enums.action.AuditAction;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.status.SubscriptionStatus;
import com.sanigest.company.enums.type.SubscriptionPlan;
import com.sanigest.company.exceptions.SubscriptionErrors;
import com.sanigest.company.messaging.outbox.SubscriptionNoticeOutbox;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.repository.CompanySubscriptionRepository;
import com.sanigest.company.repository.SubscriptionCheckoutRepository;
import com.sanigest.company.repository.SubscriptionPaymentRepository;
import com.sanigest.contract.company.event.SubscriptionNoticeEvent.Kind;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional part of the subscriptions; it never calls the gateway ({@link SubscriptionBillingService} does that,
 * without an open transaction). Every charge is applied with the subscription's row locked and only once per
 * reference.
 */
@Service
public class SubscriptionService {

    private static final int MIN_MESSAGE = 10;
    private static final int MAX_MESSAGE = 1000;
    static final Duration SUPPORT_INTERVAL = Duration.ofMinutes(10);
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^\\n]]");
    private static final Duration CHECKOUT_TTL = Duration.ofMinutes(30);
    /** It avoids suddenly notifying the companies that had already been expired for some time. */
    private static final Duration NOTICE_TOLERANCE = Duration.ofDays(1);
    private static final Logger log = LoggerFactory.getLogger(SubscriptionService.class);

    private final CompanySubscriptionRepository subscriptions;
    private final SubscriptionCheckoutRepository checkouts;
    private final SubscriptionPaymentRepository payments;
    private final CompanyRepository companies;
    private final CompanyAuthorizationService authorization;
    private final SubscriptionAccessService access;
    private final SubscriptionProperties properties;
    private final SubscriptionNoticeOutbox notices;
    private final AuditService audit;
    private final Clock clock;

    public SubscriptionService(CompanySubscriptionRepository subscriptions, SubscriptionCheckoutRepository checkouts,
            SubscriptionPaymentRepository payments, CompanyRepository companies,
            CompanyAuthorizationService authorization, SubscriptionAccessService access,
            SubscriptionProperties properties,
            SubscriptionNoticeOutbox notices, AuditService audit, Clock clock) {
        this.subscriptions = subscriptions;
        this.checkouts = checkouts;
        this.payments = payments;
        this.companies = companies;
        this.authorization = authorization;
        this.access = access;
        this.properties = properties;
        this.notices = notices;
        this.audit = audit;
        this.clock = clock;
    }

    /** In the transaction that creates the company: none is left without a subscription. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void startTrial(Company company) {
        Instant now = clock.instant();
        boolean firstTrial = subscriptions.claimTrial(company.getTaxId(), company.getId()) == 1;
        subscriptions.save(firstTrial
            ? CompanySubscription.startTrial(company.getId(), now, properties.trial(), properties.grace())
            : CompanySubscription.withoutTrial(company.getId(), now));
    }

    @Transactional(readOnly = true)
    public List<Long> companiesWithoutSubscription() {
        return subscriptions.findCompanyIdsWithoutSubscription();
    }

    /** Companies that already existed always get their trial, even if they share an RNC. */
    @Transactional
    public void backfillTrial(Long companyId) {
        companies.findByIdForUpdate(companyId).filter(company -> !subscriptions.existsById(companyId))
            .ifPresent(company -> {
            subscriptions.claimTrial(company.getTaxId(), companyId);
            subscriptions.save(CompanySubscription.startTrial(companyId, clock.instant(), properties.trial(),
                properties.grace()));
        });
    }

    @Transactional(readOnly = true)
    public SubscriptionView get(Long companyId, UUID actorId) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.SUBSCRIPTION_READ);
        return toView(subscriptions.findById(companyId).orElseThrow(SubscriptionErrors::notFound));
    }

    @Transactional
    public SubscriptionCheckout startCheckout(Long companyId, UUID actorId, SubscriptionPlan plan, String provider) {
        authorization.requirePermissionLocked(companyId, actorId, CompanyPermission.SUBSCRIPTION_MANAGE);
        Instant now = clock.instant();
        var subscription = lockSubscription(companyId);
        requireNotSuspended(subscription);
        if (canUpgrade(subscription, now) && plan == SubscriptionPlan.PRO) {
            // It expires, at the latest, with the period: the price is for the part left of this one, not of the next.
            Instant end = subscription.getPeriodEnd();
            Instant expiry = now.plus(CHECKOUT_TTL).isBefore(end) ? now.plus(CHECKOUT_TTL) : end;
            return checkouts.save(new SubscriptionCheckout(companyId, plan, properties.upgradePrice(now, end),
                SubscriptionProperties.CURRENCY, provider, actorId, expiry, true));
        }
        if (subscription.status(now) == SubscriptionStatus.ACTIVE) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, SubscriptionErrors.ALREADY_ACTIVE);
        }
        return checkouts.save(new SubscriptionCheckout(companyId, plan, properties.priceOf(plan),
            SubscriptionProperties.CURRENCY, provider, actorId, now.plus(CHECKOUT_TTL), false));
    }

    /** Payment ready to be confirmed; if it was already approved, it is returned as is ({@code completed}). */
    @Transactional(readOnly = true)
    public SubscriptionCheckout requireCheckout(Long companyId, UUID actorId, UUID checkoutId) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.SUBSCRIPTION_MANAGE);
        var checkout = checkouts.findByIdAndCompanyId(checkoutId, companyId)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Payment not found"));
        if (!checkout.isCompleted() && !clock.instant().isBefore(checkout.getExpiresAt())) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, SubscriptionErrors.CHECKOUT_EXPIRED);
        }
        if (!checkout.isCompleted()) {
            var subscription = subscriptions.findById(companyId).orElseThrow(SubscriptionErrors::notFound);
            requireNotSuspended(subscription);
            // With the payment open, SaniGest gave it Pro at no cost or another payment already upgraded the plan: it is not
            // charged.
            if (subscription.isComplimentary() || (checkout.isUpgrade() && !canUpgrade(subscription, clock.instant()))) {
                throw new ServiceException(ErrorCode.ALREADY_EXISTS, SubscriptionErrors.ALREADY_ACTIVE);
            }
        }
        return checkout;
    }

    @Transactional
    public SubscriptionView applyCheckout(UUID checkoutId, Long companyId, UUID actorId, PaymentResult result) {
        var subscription = lockSubscription(companyId);
        // With the subscription locked: two confirmations at once are applied one after the other.
        var checkout = checkouts.findByIdAndCompanyId(checkoutId, companyId).orElseThrow(SubscriptionErrors::notFound);
        if (record(subscription, checkout.getPlan(), checkout.getAmount(), result)) {
            if (checkout.isUpgrade()) {
                subscription.upgrade(checkout.getPlan(), result.card());
            } else {
                extend(subscription, checkout.getPlan(), result);
                subscription.renewWith(checkout.getPlan());
            }
            notices.paymentApproved(subscription, checkout.getAmount(), clock.instant());
            checkout.complete();
            audit.record(AuditAction.SUBSCRIPTION_ACTIVATED, actorId, companyId, null, "SUBSCRIPTION", companyId,
                "plan=" + checkout.getPlan() + ",upgrade=" + checkout.isUpgrade());
            log.info("Subscription paid: companyId={}, plan={}", companyId, checkout.getPlan());
        }
        subscriptions.flush();
        return toView(subscription);
    }

    @Transactional
    public SubscriptionView updateRenewal(Long companyId, UUID actorId, boolean autoRenew, SubscriptionPlan nextPlan) {
        authorization.requirePermissionLocked(companyId, actorId, CompanyPermission.SUBSCRIPTION_MANAGE);
        var subscription = lockSubscription(companyId);
        var status = subscription.status(clock.instant());
        if (subscription.isComplimentary() || !subscription.isPaid() || status.blocksWrites()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, SubscriptionErrors.NOT_RENEWABLE);
        }
        if (subscription.isAutoRenew() != autoRenew || subscription.getNextPlan() != nextPlan) {
            subscription.changeRenewal(autoRenew, nextPlan);
            audit.record(AuditAction.SUBSCRIPTION_RENEWAL_CHANGED, actorId, companyId, null, "SUBSCRIPTION", companyId,
                "autoRenew=" + autoRenew + ",nextPlan=" + nextPlan);
        }
        return toView(subscription);
    }

    @Transactional(readOnly = true)
    public List<RenewalCharge> dueRenewals(int limit) {
        return subscriptions.findByComplimentaryFalseAndSuspendedFalseAndNextChargeAtLessThanEqualOrderByNextChargeAt(
                clock.instant(), Limit.of(limit)).stream()
            .map(subscription -> new RenewalCharge(subscription.getCompanyId(), subscription.getNextPlan(),
                properties.priceOf(subscription.getNextPlan()),
                subscription.getCardToken(), subscription.getFailedRenewals(),
                "renewal:" + subscription.getCompanyId() + ":"
                    + subscription.getPeriodEnd().toEpochMilli() + ":" + subscription.getFailedRenewals()))
            .toList();
    }

    @Transactional
    public void applyRenewal(RenewalCharge charge, PaymentResult result) {
        var subscription = lockSubscription(charge.companyId());
        Instant now = clock.instant();
        boolean stillDue = !subscription.isSuspended() && subscription.getNextChargeAt() != null && !subscription.getNextChargeAt().isAfter(now)
            && subscription.getFailedRenewals() == charge.failedRenewals();
        // A decline that arrives late (another instance recorded it, the owner already paid or it was suspended) does not
        // count. An approved charge is always applied: the money already left the card.
        if (!result.approved() && !stillDue) {
            return;
        }
        if (record(subscription, charge.plan(), charge.amount(), result)) {
            extend(subscription, charge.plan(), result);
            notices.paymentApproved(subscription, charge.amount(), now);
        } else if (!result.approved()) {
            // Only the first decline: the daily retries do not repeat the email.
            if (subscription.getFailedRenewals() == 0) {
                notices.renewalDeclined(subscription, charge.plan(), charge.amount(), result.declineReason(), now);
            }
            subscription.renewalDeclined(now, properties.retryInterval());
        }
        log.info("Renewal: companyId={}, plan={}, approved={}", charge.companyId(), charge.plan(), result.approved());
    }

    @Transactional(readOnly = true)
    public List<Long> companiesWithDueNotice(int limit) {
        Instant now = clock.instant();
        return subscriptions.findCompanyIdsWithDueNotice(now, now.plus(properties.reminder()), now.minus(NOTICE_TOLERANCE),
            Kind.TRIAL_ENDED, Kind.READ_ONLY, Limit.of(limit));
    }

    /** With the row locked: two instances at once send a single notice, and none if they have just paid. */
    @Transactional
    public void sendDueNotice(Long companyId) {
        var subscription = lockSubscription(companyId);
        Instant now = clock.instant();
        Kind kind = subscription.dueNotice(now, properties.reminder(), NOTICE_TOLERANCE);
        if (kind != null) {
            subscription.markNoticed(kind);
            notices.appendExpiryNotice(subscription, kind, now);
        }
    }

    /** Message from the company to SaniGest, by email. One every {@link #SUPPORT_INTERVAL}, even if two people write it. */
    @Transactional
    public void contactSupport(Long companyId, CurrentUserIdentity actor, String message) {
        authorization.requirePermission(companyId, actor.userId(), CompanyPermission.SUBSCRIPTION_READ);
        String text = CONTROL.matcher(message.replace("\r\n", "\n")).replaceAll(" ").strip();
        if (text.length() < MIN_MESSAGE || text.length() > MAX_MESSAGE) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, SubscriptionErrors.MESSAGE_LENGTH);
        }
        var subscription = lockSubscription(companyId);
        Instant now = clock.instant();
        if (!subscription.requestSupport(now, SUPPORT_INTERVAL)) {
            throw new ServiceException(ErrorCode.RESOURCE_EXHAUSTED, SubscriptionErrors.SUPPORT_COOLDOWN);
        }
        notices.supportRequest(subscription, properties.supportEmail(), text, actor.email(), now);
    }

    /**
     * Counts the question before asking it, atomically. With an expired subscription there is no assistant: each answer
     * has a cost.
     */
    @Transactional
    public void useAssistantQuestion(Long companyId, UUID actorId) {
        var companyAccess = authorization.requirePermission(companyId, actorId, CompanyPermission.ASSISTANT_USE);
        if (companyAccess.readOnly()) {
            throw new ServiceException(ErrorCode.RESOURCE_EXHAUSTED, SubscriptionErrors.ASSISTANT_READ_ONLY);
        }
        int max = companyAccess.plan() == null ? 0 : companyAccess.plan().assistantQuestionsPerMonth();
        if (subscriptions.useAssistantQuestion(companyId, SubscriptionProperties.month(clock.instant()), max) == 0) {
            throw new ServiceException(ErrorCode.RESOURCE_EXHAUSTED, SubscriptionErrors.ASSISTANT_EXHAUSTED.formatted(max));
        }
    }

    /** Returns a question the assistant could not answer. */
    @Transactional
    public void returnAssistantQuestion(Long companyId, UUID actorId) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.COMPANY_READ);
        subscriptions.returnAssistantQuestion(companyId, SubscriptionProperties.month(clock.instant()));
    }

    private static void requireNotSuspended(CompanySubscription subscription) {
        if (subscription.isSuspended()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, SubscriptionErrors.SUSPENDED);
        }
    }

    /** Only within a paid period: during the grace period or without paying, the plan is chosen with a normal payment. */
    private static boolean canUpgrade(CompanySubscription subscription, Instant now) {
        return !subscription.isSuspended() && subscription.isPaid() && subscription.getPlan() == SubscriptionPlan.BASIC
            && now.isBefore(subscription.getPeriodEnd());
    }

    /** Records the attempt. {@code true} if it was approved and had not been applied already. */
    private boolean record(CompanySubscription subscription, SubscriptionPlan plan, BigDecimal amount, PaymentResult result) {
        if (result.approved() && payments.existsByReference(result.reference())) {
            return false;
        }
        Instant now = clock.instant();
        payments.save(new SubscriptionPayment(subscription.getCompanyId(), plan, amount, SubscriptionProperties.CURRENCY,
            result, now));
        return result.approved();
    }

    private void extend(CompanySubscription subscription, SubscriptionPlan plan, PaymentResult result) {
        Instant now = clock.instant();
        Instant end = properties.endOfPeriod(subscription.nextPeriodStart(now));
        if (!end.isAfter(now)) {
            end = properties.endOfPeriod(now);
        }
        subscription.activate(plan, end, properties.grace(), result.card());
    }

    private CompanySubscription lockSubscription(Long companyId) {
        return subscriptions.findByCompanyIdForUpdate(companyId).orElseThrow(SubscriptionErrors::notFound);
    }

    private SubscriptionView toView(CompanySubscription subscription) {
        Instant now = clock.instant();
        var prices = new EnumMap<SubscriptionPlan, BigDecimal>(SubscriptionPlan.class);
        for (var plan : SubscriptionPlan.values()) {
            prices.put(plan, properties.priceOf(plan));
        }
        return new SubscriptionView(subscription.getCompanyId(), subscription.getPlan(), subscription.getNextPlan(),
            subscription.status(now),
            subscription.getPeriodEnd(), subscription.getGraceUntil(), subscription.isAutoRenew(),
            subscription.getCardBrand(), subscription.getCardLast4(),
            access.paymentsAvailable(), SubscriptionProperties.CURRENCY, prices,
            payments.findTop12ByCompanyIdOrderByCreatedAtDesc(subscription.getCompanyId()),
            access.activeUsers(subscription.getCompanyId()),
            subscriptions.assistantQuestions(subscription.getCompanyId(), SubscriptionProperties.month(now)),
            canUpgrade(subscription, now) ? properties.upgradePrice(now, subscription.getPeriodEnd()) : null,
            subscription.isComplimentary(),
            subscription.getSuspensionReason());
    }
}
