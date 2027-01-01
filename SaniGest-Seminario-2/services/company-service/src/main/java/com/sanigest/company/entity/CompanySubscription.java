package com.sanigest.company.entity;

import com.sanigest.company.dtos.result.PaymentResult.SavedCard;
import com.sanigest.company.enums.status.SubscriptionStatus;
import com.sanigest.company.enums.type.SubscriptionPlan;
import com.sanigest.contract.company.event.SubscriptionNoticeEvent.Kind;

import jakarta.persistence.*;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import org.hibernate.annotations.ColumnDefault;

/**
 * A company's subscription to SaniGest (one row per company). The status is not stored: it is derived from the
 * dates with {@link #status}, so it expires on time even if no process runs.
 */
@Entity
@Table(name = "company_subscriptions")
public class CompanySubscription {

    @Id
    @Column(name = "company_id")
    private Long companyId;

    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private SubscriptionPlan plan;
    @Enumerated(EnumType.STRING) @Column(name = "next_plan", nullable = false, length = 20) private SubscriptionPlan nextPlan;
    /** {@code false} while the trial lasts (or if they never paid). */
    @Column(nullable = false) private boolean paid;
    @Column(name = "period_end", nullable = false) private Instant periodEnd;
    @Column(name = "grace_until", nullable = false) private Instant graceUntil;
    @Column(name = "auto_renew", nullable = false) private boolean autoRenew;
    @Column(name = "failed_renewals", nullable = false) private int failedRenewals;
    /** When to attempt the next automatic charge; {@code null} if none is planned. */
    @Column(name = "next_charge_at") private Instant nextChargeAt;

    /** Last expiry notice sent by email in this period; {@code null} if none. */
    @Enumerated(EnumType.STRING) @Column(name = "last_notice", length = 30) private Kind lastNotice;

    /** Pro at no cost, granted by SaniGest: while it lasts it does not expire, is not charged and gives no notices. Everything else is kept underneath. */
    @ColumnDefault("false")
    @Column(nullable = false) private boolean complimentary;

    /** Suspended by SaniGest: read-only, without charges or notices. The dates keep running underneath. */
    @ColumnDefault("false")
    @Column(nullable = false) private boolean suspended;
    /** The company sees it. {@code null} if it is not suspended. */
    @Column(name = "suspension_reason", length = 200) private String suspensionReason;

    /** The company's last message to SaniGest: it limits how often it can write. */
    @Column(name = "support_requested_at") private Instant supportRequestedAt;

    @Column(name = "card_token", length = 200) private String cardToken;
    @Column(name = "card_brand", length = 30) private String cardBrand;
    @Column(name = "card_last4", length = 4) private String cardLast4;

    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;

    protected CompanySubscription() {}

    /** Trial of the Pro plan. */
    public static CompanySubscription startTrial(Long companyId, Instant now, Duration trial, Duration grace) {
        var subscription = new CompanySubscription();
        subscription.companyId = Objects.requireNonNull(companyId, "companyId");
        subscription.plan = SubscriptionPlan.PRO;
        subscription.nextPlan = SubscriptionPlan.PRO;
        subscription.createdAt = truncateToMicros(now);
        subscription.periodEnd = truncateToMicros(now.plus(trial));
        subscription.graceUntil = subscription.periodEnd.plus(grace);
        return subscription;
    }

    /** Without a trial (that RNC or national ID already used it): read-only until it pays. */
    public static CompanySubscription withoutTrial(Long companyId, Instant now) {
        var subscription = startTrial(companyId, now, Duration.ZERO, Duration.ZERO);
        // It is told on screen when creating the company.
        subscription.lastNotice = Kind.READ_ONLY;
        return subscription;
    }

    public SubscriptionStatus status(Instant now) {
        if (suspended) {
            return SubscriptionStatus.SUSPENDED;
        }
        if (complimentary) {
            return SubscriptionStatus.ACTIVE;
        }
        if (now.isBefore(periodEnd)) {
            return paid ? SubscriptionStatus.ACTIVE : SubscriptionStatus.TRIAL;
        }
        if (paid && !autoRenew) {
            return SubscriptionStatus.CANCELED;
        }
        if (now.isBefore(graceUntil)) {
            // Just expired and still without a decline: the renewal is on its way, there is nothing to warn about.
            return paid && failedRenewals == 0 ? SubscriptionStatus.ACTIVE : SubscriptionStatus.PAST_DUE;
        }
        return SubscriptionStatus.READ_ONLY;
    }

    /** From when it becomes read-only if nobody pays. */
    public Instant blockedAt() {
        return paid && !autoRenew ? periodEnd : graceUntil;
    }

    /**
     * Expiry notice due now and not sent yet, or {@code null}. Same rule as
     * {@code CompanySubscriptionRepository.findCompanyIdsWithDueNotice}.
     *
     * @param reminder  how long before the end the notice is given
     * @param tolerance once this much time has passed in read-only no notice is given: it would be
     * old news
     */
    public Kind dueNotice(Instant now, Duration reminder, Duration tolerance) {
        if (complimentary || suspended) {
            return null;
        }
        Kind due = null;
        if (!now.isBefore(blockedAt())) {
            due = blockedAt().isAfter(now.minus(tolerance)) ? Kind.READ_ONLY : null;
        } else if (paid && autoRenew) {
            return null;
        } else if (!now.isBefore(periodEnd)) {
            due = Kind.TRIAL_ENDED;
        } else if (lastNotice == null && !now.isBefore(periodEnd.minus(reminder))) {
            due = paid ? Kind.PLAN_ENDING : Kind.TRIAL_ENDING;
        }
        return due == lastNotice ? null : due;
    }

    public void markNoticed(Kind kind) {
        lastNotice = Objects.requireNonNull(kind, "kind");
    }

    /**
     * Start of the period being paid now. The remaining days of the trial or of the current period are not lost; a
     * late renewal within the grace period keeps its date, and after it, it starts today.
     */
    public Instant nextPeriodStart(Instant now) {
        boolean continues = now.isBefore(periodEnd) || (paid && autoRenew && now.isBefore(graceUntil));
        return continues ? periodEnd : truncateToMicros(now);
    }

    /** Applies an approved charge. */
    public void activate(SubscriptionPlan paidPlan, Instant newPeriodEnd, Duration grace, SavedCard card) {
        plan = Objects.requireNonNull(paidPlan, "paidPlan");
        paid = true;
        periodEnd = truncateToMicros(newPeriodEnd);
        graceUntil = periodEnd.plus(grace);
        failedRenewals = 0;
        lastNotice = null;
        saveCard(card);
        nextChargeAt = autoRenew ? periodEnd : null;
    }

    /** Immediate move to a higher plan: same period and same renewal date. */
    public void upgrade(SubscriptionPlan higher, SavedCard card) {
        plan = Objects.requireNonNull(higher, "higher");
        nextPlan = higher;
        saveCard(card);
    }

    private void saveCard(SavedCard card) {
        cardToken = card.token();
        cardBrand = card.brand();
        cardLast4 = card.last4();
    }

    /** A payment made by the owner also turns automatic renewal back on with that plan. */
    public void renewWith(SubscriptionPlan next) {
        nextPlan = Objects.requireNonNull(next, "next");
        autoRenew = true;
        nextChargeAt = periodEnd;
    }

    public void renewalDeclined(Instant now, Duration retryInterval) {
        failedRenewals++;
        Instant retry = truncateToMicros(now.plus(retryInterval));
        nextChargeAt = retry.isBefore(graceUntil) ? retry : null;
    }

    public void changeRenewal(boolean renew, SubscriptionPlan next) {
        nextPlan = Objects.requireNonNull(next, "next");
        if (autoRenew != renew) {
            autoRenew = renew;
            nextChargeAt = renew ? periodEnd : null;
        }
    }

    /** It is no longer charged. The trial or the paid period keep running underneath. */
    public void grantComplimentary() {
        complimentary = true;
        autoRenew = false;
        nextChargeAt = null;
        failedRenewals = 0;
    }

    /** Goes back to what it had left, with the full grace period if it has nothing left. */
    public void revokeComplimentary(Instant now, Duration grace) {
        complimentary = false;
        resume(now, grace);
    }

    /** {@code false} if it already sent a message less than {@code cooldown} ago. */
    public boolean requestSupport(Instant now, Duration cooldown) {
        if (supportRequestedAt != null && now.isBefore(supportRequestedAt.plus(cooldown))) {
            return false;
        }
        supportRequestedAt = truncateToMicros(now);
        return true;
    }

    public void suspend(String reason) {
        suspended = true;
        suspensionReason = Objects.requireNonNull(reason, "reason");
    }

    /** Goes back to what it had left, with the full grace period if it has nothing left. */
    public void reactivate(Instant now, Duration grace) {
        suspended = false;
        suspensionReason = null;
        if (!complimentary) {
            resume(now, grace);
        }
    }

    /** Only while it has no paid plan. The end of trial notice will be sent again. */
    public void extendTrial(Instant newEnd, Duration grace) {
        periodEnd = truncateToMicros(newEnd);
        graceUntil = periodEnd.plus(grace);
        lastNotice = null;
    }

    /**
     * If the trial or the paid period ended in the meantime, it is not charged by surprise or blocked on the spot: it has
     * the full grace period to pay.
     */
    private void resume(Instant now, Duration grace) {
        if (!now.isBefore(periodEnd)) {
            paid = false;
            autoRenew = false;
            nextChargeAt = null;
            failedRenewals = 0;
            periodEnd = truncateToMicros(now);
            graceUntil = periodEnd.plus(grace);
            // "The trial ended" would not be true; the read-only notice will be sent.
            lastNotice = Kind.TRIAL_ENDED;
        }
    }

    private static Instant truncateToMicros(Instant value) {
        return value.truncatedTo(ChronoUnit.MICROS);
    }

    public Long getCompanyId() { return companyId; }
    /** Plan that applies now. */
    public SubscriptionPlan getPlan() { return complimentary ? SubscriptionPlan.PRO : plan; }
    public boolean isComplimentary() { return complimentary; }
    public boolean isSuspended() { return suspended; }
    public String getSuspensionReason() { return suspensionReason; }
    public SubscriptionPlan getNextPlan() { return nextPlan; }
    public boolean isPaid() { return paid; }
    public Instant getPeriodEnd() { return periodEnd; }
    public Instant getGraceUntil() { return graceUntil; }
    public boolean isAutoRenew() { return autoRenew; }
    public int getFailedRenewals() { return failedRenewals; }
    public Instant getNextChargeAt() { return nextChargeAt; }
    public String getCardToken() { return cardToken; }
    public String getCardBrand() { return cardBrand; }
    public String getCardLast4() { return cardLast4; }
}
