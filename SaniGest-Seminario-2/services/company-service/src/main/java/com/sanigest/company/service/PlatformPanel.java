package com.sanigest.company.service;

import com.sanigest.company.config.SubscriptionProperties;
import com.sanigest.company.dtos.CurrentUserIdentity;
import com.sanigest.company.dtos.PageQuery;
import com.sanigest.company.dtos.PageResult;
import com.sanigest.company.dtos.PlatformViews.Access;
import com.sanigest.company.dtos.PlatformViews.CompanyDetail;
import com.sanigest.company.dtos.PlatformViews.CompanyFilter;
import com.sanigest.company.dtos.PlatformViews.CompanyRow;
import com.sanigest.company.dtos.PlatformViews.Payment;
import com.sanigest.company.dtos.PlatformViews.Summary;
import com.sanigest.company.entity.CompanySubscription;
import com.sanigest.company.enums.PlatformAction;
import com.sanigest.company.enums.PlatformSituation;
import com.sanigest.company.repository.CompanySubscriptionRepository;
import com.sanigest.company.repository.PlatformRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.CorrelationId;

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
public class PlatformPanel {

    static final String REASON_LENGTH = "reason: Escribe el motivo, de 5 a 200 caracteres";
    static final String NOT_EXTENDABLE = "Solo se extiende la prueba de una empresa sin plan pagado, sin Pro sin costo y sin suspender";
    static final int MAX_TRIAL_DAYS = 90;
    static final String TRIAL_END = "endsOn: Elige una fecha posterior al fin actual de la prueba y a no más de "
        + MAX_TRIAL_DAYS + " días de hoy";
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

    public PlatformPanel(PlatformRepository repository, CompanySubscriptionRepository subscriptions,
            SubscriptionProperties properties, Clock clock) {
        this.repository = repository;
        this.subscriptions = subscriptions;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public Summary summary(CurrentUserIdentity actor) {
        viewed(actor, PlatformAction.SUMMARY_VIEWED);
        Instant now = clock.instant();
        int[] trials = repository.trialOutcome(now);
        BigDecimal expected = repository.renewingByPlan(now).entrySet().stream()
            .map(e -> properties.priceOf(e.getKey()).multiply(BigDecimal.valueOf(e.getValue())))
            .reduce(new BigDecimal("0.00"), BigDecimal::add);
        return new Summary(repository.countByStatus(now), expected,
            repository.months(SubscriptionProperties.month(now), MONTHS), trials[0], trials[1],
            repository.count(PlatformSituation.TRIAL_ENDING, now, TRIAL_ENDING),
            repository.count(PlatformSituation.RENEWAL_FAILED, now, TRIAL_ENDING));
    }

    @Transactional
    public PageResult<CompanyRow> companies(CurrentUserIdentity actor, CompanyFilter filter) {
        viewed(actor, PlatformAction.COMPANIES_VIEWED);
        Instant now = clock.instant();
        return repository.companies(filter, now, TRIAL_ENDING, SubscriptionProperties.month(now));
    }

    /** It is always recorded, with the reason. */
    @Transactional
    public CompanyDetail open(CurrentUserIdentity actor, long companyId, String reason) {
        String why = requireReason(reason);
        var detail = detail(companyId);
        save(actor, PlatformAction.COMPANY_OPENED, companyId, detail.company().name(), why);
        return detail;
    }

    /**
     * Grants or removes the Pro plan at no cost (e.g. to the owners' own companies). Repeating it neither changes nor
     * records anything.
     */
    @Transactional
    public CompanyDetail setComplimentary(CurrentUserIdentity actor, long companyId, boolean complimentary, String reason) {
        String why = requireReason(reason);
        var subscription = locked(companyId);
        boolean changes = subscription.isComplimentary() != complimentary;
        if (changes && complimentary) {
            subscription.grantComplimentary();
        } else if (changes) {
            subscription.revokeComplimentary(clock.instant(), properties.grace());
        }
        return changed(actor, companyId, changes,
            complimentary ? PlatformAction.COMPLIMENTARY_GRANTED : PlatformAction.COMPLIMENTARY_REVOKED, why);
    }

    /**
     * Extends the trial to the end of {@code endsOn}, even if it already expired. The date is asked for, not the days to
     * add, so that repeating it does not extend it twice.
     */
    @Transactional
    public CompanyDetail extendTrial(CurrentUserIdentity actor, long companyId, LocalDate endsOn, String reason) {
        String why = requireReason(reason);
        var subscription = locked(companyId);
        if (subscription.isPaid() || subscription.isComplimentary() || subscription.isSuspended()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, NOT_EXTENDABLE);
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
        return changed(actor, companyId, changes, PlatformAction.TRIAL_EXTENDED, why);
    }

    /** Suspends (read-only, without charges) or reactivates a company. The company sees why it was suspended. Repeating it neither changes nor records anything. */
    @Transactional
    public CompanyDetail setSuspended(CurrentUserIdentity actor, long companyId, boolean suspended, String reason) {
        String why = requireReason(reason);
        var subscription = locked(companyId);
        boolean changes = subscription.isSuspended() != suspended;
        if (changes && suspended) {
            subscription.suspend(why);
        } else if (changes) {
            subscription.reactivate(clock.instant(), properties.grace());
        }
        return changed(actor, companyId, changes,
            suspended ? PlatformAction.COMPANY_SUSPENDED : PlatformAction.COMPANY_REACTIVATED, why);
    }

    /** Locked: a payment or a renewal at the same time is applied before or after, not halfway. */
    private CompanySubscription locked(long companyId) {
        return subscriptions.findByCompanyIdForUpdate(companyId).orElseThrow(PlatformPanel::notFound);
    }

    private CompanyDetail changed(CurrentUserIdentity actor, long companyId, boolean changes, PlatformAction action, String why) {
        subscriptions.flush();
        var detail = detail(companyId);
        if (changes) {
            save(actor, action, companyId, detail.company().name(), why);
        }
        return detail;
    }

    @Transactional
    public PageResult<Payment> payments(CurrentUserIdentity actor, PageQuery page, Boolean approved) {
        viewed(actor, PlatformAction.PAYMENTS_VIEWED);
        return repository.payments(page, approved);
    }

    @Transactional
    public PageResult<Access> accesses(CurrentUserIdentity actor, PageQuery page) {
        viewed(actor, PlatformAction.ACCESSES_VIEWED);
        return repository.accesses(page);
    }

    private CompanyDetail detail(long companyId) {
        Instant now = clock.instant();
        var company = repository.company(companyId, now, SubscriptionProperties.month(now))
            .orElseThrow(PlatformPanel::notFound);
        return new CompanyDetail(company, repository.lastPayments(companyId, LAST_PAYMENTS));
    }

    private static String requireReason(String reason) {
        String why = reason.strip();
        if (why.length() < MIN_REASON || why.length() > MAX_REASON) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, REASON_LENGTH);
        }
        return why;
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, "Empresa no encontrada");
    }

    private void viewed(CurrentUserIdentity actor, PlatformAction action) {
        if (!repository.accessedSince(actor.userId(), action, clock.instant().minus(REPEATED_VIEW))) {
            save(actor, action, null, null, null);
        }
    }

    private void save(CurrentUserIdentity actor, PlatformAction action, Long companyId, String companyName, String reason) {
        repository.saveAccess(new Access(UUID.randomUUID(), clock.instant(), actor.email(), action, companyId, companyName,
            reason), actor.userId(), CorrelationId.current());
    }
}
