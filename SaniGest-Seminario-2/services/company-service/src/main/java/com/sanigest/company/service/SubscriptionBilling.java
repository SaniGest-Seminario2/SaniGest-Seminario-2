package com.sanigest.company.service;

import com.sanigest.company.config.SubscriptionProperties;
import com.sanigest.company.dtos.CheckoutResult;
import com.sanigest.company.dtos.CurrentUserIdentity;
import com.sanigest.company.dtos.RenewalCharge;
import com.sanigest.company.dtos.SubscriptionView;
import com.sanigest.company.entity.SubscriptionCheckout;
import com.sanigest.company.enums.SubscriptionPlan;
import com.sanigest.company.payment.PaymentGateway;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Coordina la pasarela con {@link SubscriptionService}: leer → cobrar <b>sin</b> transacción → aplicar. Si el proceso
 * cae después de cobrar, repetir la operación usa la misma clave y no cobra dos veces.
 */
@Component
public class SubscriptionBilling {

    static final String NO_GATEWAY = "Los pagos con tarjeta no están disponibles";
    private static final int BATCH = 50;
    private static final Logger log = LoggerFactory.getLogger(SubscriptionBilling.class);

    private final SubscriptionService service;
    private final PaymentGateway gateway;

    public SubscriptionBilling(SubscriptionService service, ObjectProvider<PaymentGateway> gateway) {
        this.service = service;
        this.gateway = gateway.getIfAvailable();
    }

    public SubscriptionView get(Long companyId, UUID actorId) {
        return service.get(companyId, actorId);
    }

    public SubscriptionCheckout startCheckout(Long companyId, UUID actorId, SubscriptionPlan plan) {
        return service.startCheckout(companyId, actorId, plan, requireGateway().provider());
    }

    public CheckoutResult confirmCheckout(Long companyId, UUID actorId, UUID checkoutId, String paymentResult) {
        var available = requireGateway();
        var checkout = service.requireCheckout(companyId, actorId, checkoutId);
        if (checkout.isCompleted()) {
            return new CheckoutResult(true, null, service.get(companyId, actorId));
        }
        var result = available.confirm("checkout:" + checkoutId, checkout.getAmount(), checkout.getCurrency(), paymentResult);
        var view = service.applyCheckout(checkoutId, companyId, actorId, result);
        return new CheckoutResult(result.approved(), result.declineReason(), view);
    }

    public SubscriptionView updateRenewal(Long companyId, UUID actorId, boolean autoRenew, SubscriptionPlan plan) {
        return service.updateRenewal(companyId, actorId, autoRenew, plan);
    }

    public void contactSupport(Long companyId, CurrentUserIdentity actor, String message) {
        service.contactSupport(companyId, actor, message);
    }

    public void useAssistantQuestion(Long companyId, UUID actorId) {
        service.useAssistantQuestion(companyId, actorId);
    }

    public void returnAssistantQuestion(Long companyId, UUID actorId) {
        service.returnAssistantQuestion(companyId, actorId);
    }

    /** Un fallo en una empresa no detiene a las demás; se reintenta en la siguiente ronda con la misma clave. */
    public void renewDue() {
        if (gateway == null) {
            return;
        }
        for (RenewalCharge charge : service.dueRenewals(BATCH)) {
            try {
                service.applyRenewal(charge, gateway.charge(charge.idempotencyKey(), charge.amount(),
                    SubscriptionProperties.CURRENCY, charge.cardToken()));
            } catch (RuntimeException e) {
                log.error("No se pudo renovar la suscripción: companyId={}", charge.companyId(), e);
            }
        }
    }

    /** Avisos de vencimiento. Sin pasarela no hay: nada se bloquea y nadie podría pagar. */
    public void notifyDue() {
        if (gateway == null) {
            return;
        }
        for (Long companyId : service.companiesWithDueNotice(BATCH)) {
            try {
                service.sendDueNotice(companyId);
            } catch (RuntimeException e) {
                log.error("No se pudo avisar del vencimiento: companyId={}", companyId, e);
            }
        }
    }

    private PaymentGateway requireGateway() {
        if (gateway == null) {
            throw new ServiceException(ErrorCode.UNAVAILABLE, NO_GATEWAY);
        }
        return gateway;
    }
}
