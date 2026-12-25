package com.sanigest.company.entity;

import com.sanigest.company.enums.SubscriptionPlan;
import com.sanigest.company.enums.SubscriptionStatus;
import com.sanigest.company.payment.PaymentResult.SavedCard;
import com.sanigest.contract.company.event.SubscriptionNoticeEvent.Kind;

import jakarta.persistence.*;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import org.hibernate.annotations.ColumnDefault;

/**
 * Suscripción de una empresa a SaniGest (una fila por empresa). El estado no se guarda: se deriva de las fechas con
 * {@link #status}, así que vence a su hora aunque ningún proceso se ejecute.
 */
@Entity
@Table(name = "company_subscriptions")
public class CompanySubscription {

    @Id
    @Column(name = "company_id")
    private Long companyId;

    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private SubscriptionPlan plan;
    @Enumerated(EnumType.STRING) @Column(name = "next_plan", nullable = false, length = 20) private SubscriptionPlan nextPlan;
    /** {@code false} mientras dura la prueba (o si nunca pagó). */
    @Column(nullable = false) private boolean paid;
    @Column(name = "period_end", nullable = false) private Instant periodEnd;
    @Column(name = "grace_until", nullable = false) private Instant graceUntil;
    @Column(name = "auto_renew", nullable = false) private boolean autoRenew;
    @Column(name = "failed_renewals", nullable = false) private int failedRenewals;
    /** Cuándo intentar el próximo cobro automático; {@code null} si no hay ninguno previsto. */
    @Column(name = "next_charge_at") private Instant nextChargeAt;

    /** Último aviso de vencimiento enviado por correo en este periodo; {@code null} si ninguno. */
    @Enumerated(EnumType.STRING) @Column(name = "last_notice", length = 30) private Kind lastNotice;

    /** Pro sin costo, dado por SaniGest: mientras dure no vence, no se cobra ni avisa. Lo demás se conserva debajo. */
    @ColumnDefault("false")
    @Column(nullable = false) private boolean complimentary;

    /** Suspendida por SaniGest: solo lectura, sin cobros ni avisos. Las fechas siguen corriendo debajo. */
    @ColumnDefault("false")
    @Column(nullable = false) private boolean suspended;
    /** Lo ve la empresa. {@code null} si no está suspendida. */
    @Column(name = "suspension_reason", length = 200) private String suspensionReason;

    /** Último mensaje de la empresa a SaniGest: limita cada cuánto puede escribir. */
    @Column(name = "support_requested_at") private Instant supportRequestedAt;

    @Column(name = "card_token", length = 200) private String cardToken;
    @Column(name = "card_brand", length = 30) private String cardBrand;
    @Column(name = "card_last4", length = 4) private String cardLast4;

    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;

    protected CompanySubscription() {}

    /** Prueba del plan Pro. */
    public static CompanySubscription trial(Long companyId, Instant now, Duration trial, Duration grace) {
        var s = new CompanySubscription();
        s.companyId = Objects.requireNonNull(companyId, "companyId");
        s.plan = SubscriptionPlan.PRO;
        s.nextPlan = SubscriptionPlan.PRO;
        s.createdAt = micros(now);
        s.periodEnd = micros(now.plus(trial));
        s.graceUntil = s.periodEnd.plus(grace);
        return s;
    }

    /** Sin prueba (ese RNC o cédula ya la usó): solo lectura hasta que pague. */
    public static CompanySubscription withoutTrial(Long companyId, Instant now) {
        var s = trial(companyId, now, Duration.ZERO, Duration.ZERO);
        // Se le dice en pantalla al crear la empresa.
        s.lastNotice = Kind.READ_ONLY;
        return s;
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
            // Recién vencida y aún sin rechazo: la renovación está en camino, no hay nada que avisar.
            return paid && failedRenewals == 0 ? SubscriptionStatus.ACTIVE : SubscriptionStatus.PAST_DUE;
        }
        return SubscriptionStatus.READ_ONLY;
    }

    /** Desde cuándo queda en solo lectura si nadie paga. */
    public Instant blockedAt() {
        return paid && !autoRenew ? periodEnd : graceUntil;
    }

    /**
     * Aviso de vencimiento que toca ahora y aún no se envió, o {@code null}. Misma regla que
     * {@code CompanySubscriptionRepository.findCompanyIdsWithDueNotice}.
     *
     * @param reminder  cuánto antes del fin se avisa
     * @param tolerance pasado ese tiempo en solo lectura ya no se avisa: sería noticia vieja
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

    public void noticed(Kind kind) {
        lastNotice = Objects.requireNonNull(kind, "kind");
    }

    /**
     * Inicio del periodo que se paga ahora. No se pierden los días restantes de la prueba o del periodo vigente; una
     * renovación atrasada dentro de la gracia conserva su fecha, y después de ella empieza hoy.
     */
    public Instant nextPeriodStart(Instant now) {
        boolean continues = now.isBefore(periodEnd) || (paid && autoRenew && now.isBefore(graceUntil));
        return continues ? periodEnd : micros(now);
    }

    /** Aplica un cobro aprobado. */
    public void activate(SubscriptionPlan paidPlan, Instant newPeriodEnd, Duration grace, SavedCard card) {
        plan = Objects.requireNonNull(paidPlan, "paidPlan");
        paid = true;
        periodEnd = micros(newPeriodEnd);
        graceUntil = periodEnd.plus(grace);
        failedRenewals = 0;
        lastNotice = null;
        saveCard(card);
        nextChargeAt = autoRenew ? periodEnd : null;
    }

    /** Paso inmediato a un plan superior: mismo periodo y misma fecha de renovación. */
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

    /** Un pago hecho por el propietario también reactiva la renovación automática con ese plan. */
    public void renewWith(SubscriptionPlan next) {
        nextPlan = Objects.requireNonNull(next, "next");
        autoRenew = true;
        nextChargeAt = periodEnd;
    }

    public void renewalDeclined(Instant now, Duration retryInterval) {
        failedRenewals++;
        Instant retry = micros(now.plus(retryInterval));
        nextChargeAt = retry.isBefore(graceUntil) ? retry : null;
    }

    public void changeRenewal(boolean renew, SubscriptionPlan next) {
        nextPlan = Objects.requireNonNull(next, "next");
        if (autoRenew != renew) {
            autoRenew = renew;
            nextChargeAt = renew ? periodEnd : null;
        }
    }

    /** Deja de cobrarse. La prueba o el periodo pagado siguen corriendo debajo. */
    public void grantComplimentary() {
        complimentary = true;
        autoRenew = false;
        nextChargeAt = null;
        failedRenewals = 0;
    }

    /** Vuelve a lo que le quedaba, con la gracia completa si ya no le queda nada. */
    public void revokeComplimentary(Instant now, Duration grace) {
        complimentary = false;
        resume(now, grace);
    }

    /** {@code false} si ya envió un mensaje hace menos de {@code cooldown}. */
    public boolean requestSupport(Instant now, Duration cooldown) {
        if (supportRequestedAt != null && now.isBefore(supportRequestedAt.plus(cooldown))) {
            return false;
        }
        supportRequestedAt = micros(now);
        return true;
    }

    public void suspend(String reason) {
        suspended = true;
        suspensionReason = Objects.requireNonNull(reason, "reason");
    }

    /** Vuelve a lo que le quedaba, con la gracia completa si ya no le queda nada. */
    public void reactivate(Instant now, Duration grace) {
        suspended = false;
        suspensionReason = null;
        if (!complimentary) {
            resume(now, grace);
        }
    }

    /** Solo mientras no tenga un plan pagado. El aviso de fin de prueba volverá a enviarse. */
    public void extendTrial(Instant newEnd, Duration grace) {
        periodEnd = micros(newEnd);
        graceUntil = periodEnd.plus(grace);
        lastNotice = null;
    }

    /**
     * Si la prueba o el periodo pagado terminó entretanto, no se cobra por sorpresa ni se bloquea en el momento: tiene la
     * gracia completa para pagar.
     */
    private void resume(Instant now, Duration grace) {
        if (!now.isBefore(periodEnd)) {
            paid = false;
            autoRenew = false;
            nextChargeAt = null;
            failedRenewals = 0;
            periodEnd = micros(now);
            graceUntil = periodEnd.plus(grace);
            // "Terminó la prueba" no sería cierto; el aviso de solo lectura sí se enviará.
            lastNotice = Kind.TRIAL_ENDED;
        }
    }

    private static Instant micros(Instant value) {
        return value.truncatedTo(ChronoUnit.MICROS);
    }

    public Long getCompanyId() { return companyId; }
    /** Plan que se aplica ahora. */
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
