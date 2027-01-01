package com.sanigest.company.service;

import com.sanigest.company.client.provider.PaymentGateway;
import com.sanigest.company.config.properties.SubscriptionProperties;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.result.CheckoutResult;
import com.sanigest.company.dtos.view.RenewalCharge;
import com.sanigest.company.dtos.view.SubscriptionView;
import com.sanigest.company.entity.SubscriptionCheckout;
import com.sanigest.company.enums.type.SubscriptionPlan;
import com.sanigest.company.exceptions.SubscriptionErrors;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Coordinates the gateway with {@link SubscriptionService}: read → charge <b>without</b> a transaction → apply. If
 * the process crashes after charging, repeating the operation uses the same key and does not charge twice.
 */
@Component
public class SubscriptionBillingService {

    private static final int BATCH = 50;
    private static final Logger log = LoggerFactory.getLogger(SubscriptionBillingService.class);

    private final SubscriptionService service;
    private final PaymentGateway gateway;

    public SubscriptionBillingService(SubscriptionService service, ObjectProvider<PaymentGateway> gateway) {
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

    /** A failure in one company does not stop the others; it is retried in the next round with the same key. */
    public void renewDue() {
        if (gateway == null) {
            return;
        }
        for (RenewalCharge charge : service.dueRenewals(BATCH)) {
            try {
                service.applyRenewal(charge, gateway.charge(charge.idempotencyKey(), charge.amount(),
                    SubscriptionProperties.CURRENCY, charge.cardToken()));
            } catch (RuntimeException exception) {
                log.error("Could not renew the subscription: companyId={}", charge.companyId(), exception);
            }
        }
    }

    /** Expiry notices. Without a gateway there are none: nothing is blocked and nobody could pay. */
    public void notifyDue() {
        if (gateway == null) {
            return;
        }
        for (Long companyId : service.companiesWithDueNotice(BATCH)) {
            try {
                service.sendDueNotice(companyId);
            } catch (RuntimeException exception) {
                log.error("Could not notify the expiry: companyId={}", companyId, exception);
            }
        }
    }

    private PaymentGateway requireGateway() {
        if (gateway == null) {
            throw new ServiceException(ErrorCode.UNAVAILABLE, SubscriptionErrors.NO_GATEWAY);
        }
        return gateway;
    }
}
