package com.sanigest.company.service;

import com.sanigest.company.config.properties.SubscriptionProperties;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.query.PageQuery;
import com.sanigest.company.dtos.view.PlatformViews.Access;
import com.sanigest.company.dtos.view.PlatformViews.CompanyDetail;
import com.sanigest.company.dtos.view.PlatformViews.CompanyFilter;
import com.sanigest.company.dtos.view.PlatformViews.CompanyRow;
import com.sanigest.company.dtos.view.PlatformViews.Payment;
import com.sanigest.company.dtos.view.PlatformViews.Summary;
import com.sanigest.company.entity.CompanySubscription;
import com.sanigest.company.enums.action.PlatformAction;
import com.sanigest.company.enums.status.PlatformSituation;
import com.sanigest.company.exceptions.PlatformErrors;
import com.sanigest.company.repository.CompanySubscriptionRepository;
import com.sanigest.company.repository.PlatformRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.paging.PageResult;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Queries and actions of SaniGest's owners on the companies (docs/platform-panel.md). The caller already checked
 * {@code PlatformAccess}. Each query records who made it in the same transaction that reads it: if it cannot be recorded,
 * nothing is returned.
 */
@Service
public class PlatformAdministrationService {

    static final int MAX_TRIAL_DAYS = 90;
    static final String TRIAL_END = "endsOn: trialEnd(days=" + MAX_TRIAL_DAYS + ")";
    private static final int MIN_REASON = 5;
    private static final int MAX_REASON = 200;
    private static final int MONTHS = 6;
    private static final int LAST_PAYMENTS = 12;
    static final Duration TRIAL_ENDING = Duration.ofDays(7);
    /** Reloading or changing page does not fill the log: one entry per person, screen and hour. */
    static final Duration REPEATED_VIEW = Duration.ofHours(1);

    private final PlatformRepository repository;
    private final CompanySubscriptionRepository subscriptions;
    private final SubscriptionProperties properties;
    private final Clock clock;

    public PlatformAdministrationService(PlatformRepository repository, CompanySubscriptionRepository subscriptions,
            SubscriptionProperties properties, Clock clock) {
        this.repository = repository;
        this.subscriptions = subscriptions;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public Summary getSummary(CurrentUserIdentity actor) {
        recordView(actor, PlatformAction.SUMMARY_VIEWED);
        Instant now = clock.instant();
        int[] trials = repository.trialOutcome(now);
        BigDecimal expected = repository.renewingByPlan(now).entrySet().stream()
            .map(entry -> properties.priceOf(entry.getKey()).multiply(BigDecimal.valueOf(entry.getValue())))
            .reduce(new BigDecimal("0.00"), BigDecimal::add);
        return new Summary(repository.countByStatus(now), expected,
            repository.findMonths(SubscriptionProperties.month(now), MONTHS), trials[0], trials[1],
            repository.count(PlatformSituation.TRIAL_ENDING, now, TRIAL_ENDING),
            repository.count(PlatformSituation.RENEWAL_FAILED, now, TRIAL_ENDING));
    }

    @Transactional
    public PageResult<CompanyRow> listCompanies(CurrentUserIdentity actor, CompanyFilter filter) {
        recordView(actor, PlatformAction.COMPANIES_VIEWED);
        Instant now = clock.instant();
        return repository.findCompanies(filter, now, TRIAL_ENDING, SubscriptionProperties.month(now));
    }

    /** It is always recorded, with the reason. */
    @Transactional
    public CompanyDetail open(CurrentUserIdentity actor, long companyId, String reason) {
        String requiredReason = requireReason(reason);
        var detail = getDetail(companyId);
        save(actor, PlatformAction.COMPANY_OPENED, companyId, detail.company().name(), requiredReason);
        return detail;
    }

    /**
     * Grants or removes the Pro plan at no cost (e.g. to the owners' own companies). Repeating it neither changes nor
     * records anything.
     */
    @Transactional
    public CompanyDetail setComplimentary(CurrentUserIdentity actor, long companyId, boolean complimentary, String reason) {
        String requiredReason = requireReason(reason);
        var subscription = lockSubscription(companyId);
        boolean changes = subscription.isComplimentary() != complimentary;
        if (changes && complimentary) {
            subscription.grantComplimentary();
        } else if (changes) {
            subscription.revokeComplimentary(clock.instant(), properties.grace());
        }
        return recordChange(actor, companyId, changes,
            complimentary ? PlatformAction.COMPLIMENTARY_GRANTED : PlatformAction.COMPLIMENTARY_REVOKED,
            requiredReason);
    }

    /**
     * Extends the trial to the end of {@code endsOn}, even if it already expired. The date is asked for, not the days to
     * add, so that repeating it does not extend it twice.
     */
    @Transactional
    public CompanyDetail extendTrial(CurrentUserIdentity actor, long companyId, LocalDate endsOn, String reason) {
        String requiredReason = requireReason(reason);
        var subscription = lockSubscription(companyId);
        if (subscription.isPaid() || subscription.isComplimentary() || subscription.isSuspended()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, PlatformErrors.NOT_EXTENDABLE);
        }
        Instant now = clock.instant();
        Instant end = SubscriptionProperties.endOf(endsOn);
        boolean changes = !end.equals(subscription.getPeriodEnd());
        if (end.isBefore(subscription.getPeriodEnd()) || !end.isAfter(now)
                || endsOn.isAfter(SubscriptionProperties.today(now).plusDays(MAX_TRIAL_DAYS))) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, TRIAL_END);
        }
        if (changes) {
            subscription.extendTrial(end, properties.grace());
        }
        return recordChange(actor, companyId, changes, PlatformAction.TRIAL_EXTENDED, requiredReason);
    }

    /** Suspends (read-only, without charges) or reactivates a company. The company sees why it was suspended. Repeating it neither changes nor records anything. */
    @Transactional
    public CompanyDetail setSuspended(CurrentUserIdentity actor, long companyId, boolean suspended, String reason) {
        String requiredReason = requireReason(reason);
        var subscription = lockSubscription(companyId);
        boolean changes = subscription.isSuspended() != suspended;
        if (changes && suspended) {
            subscription.suspend(requiredReason);
        } else if (changes) {
            subscription.reactivate(clock.instant(), properties.grace());
        }
        return recordChange(actor, companyId, changes,
            suspended ? PlatformAction.COMPANY_SUSPENDED : PlatformAction.COMPANY_REACTIVATED, requiredReason);
    }

    /** Locked: a payment or a renewal at the same time is applied before or after, not halfway. */
    private CompanySubscription lockSubscription(long companyId) {
        return subscriptions.findByCompanyIdForUpdate(companyId).orElseThrow(PlatformErrors::notFound);
    }

    private CompanyDetail recordChange(CurrentUserIdentity actor, long companyId, boolean changes,
        PlatformAction action, String requiredReason) {
        subscriptions.flush();
        var detail = getDetail(companyId);
        if (changes) {
            save(actor, action, companyId, detail.company().name(), requiredReason);
        }
        return detail;
    }

    @Transactional
    public PageResult<Payment> listPayments(CurrentUserIdentity actor, PageQuery page, Boolean approved) {
        recordView(actor, PlatformAction.PAYMENTS_VIEWED);
        return repository.findPayments(page, approved);
    }

    @Transactional
    public PageResult<Access> listAccesses(CurrentUserIdentity actor, PageQuery page) {
        recordView(actor, PlatformAction.ACCESSES_VIEWED);
        return repository.findAccesses(page);
    }

    private CompanyDetail getDetail(long companyId) {
        Instant now = clock.instant();
        var company = repository.findCompany(companyId, now, SubscriptionProperties.month(now))
            .orElseThrow(PlatformErrors::notFound);
        return new CompanyDetail(company, repository.lastPayments(companyId, LAST_PAYMENTS));
    }

    private static String requireReason(String reason) {
        String requiredReason = reason.strip();
        if (requiredReason.length() < MIN_REASON || requiredReason.length() > MAX_REASON) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, PlatformErrors.REASON_LENGTH);
        }
        return requiredReason;
    }

    private void recordView(CurrentUserIdentity actor, PlatformAction action) {
        if (!repository.accessedSince(actor.userId(), action, clock.instant().minus(REPEATED_VIEW))) {
            save(actor, action, null, null, null);
        }
    }

    private void save(CurrentUserIdentity actor, PlatformAction action, Long companyId, String companyName, String reason) {
        repository.saveAccess(new Access(UUID.randomUUID(), clock.instant(), actor.email(), action, companyId, companyName,
            reason), actor.userId(), CorrelationId.current());
    }
}
