package com.sanigest.company.service;

import com.sanigest.company.payment.PaymentGateway;
import com.sanigest.company.repository.CompanySubscriptionRepository;

import java.time.Clock;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * ¿La empresa quedó en solo lectura? Sin pasarela configurada nunca: no se bloquea a quien no tiene cómo pagar. Una
 * empresa sin fila (anterior a las suscripciones y aún sin su prueba inicial) tampoco se bloquea.
 */
@Component
public class SubscriptionAccess {

    private final CompanySubscriptionRepository subscriptions;
    private final boolean enforced;
    private final Clock clock;

    public SubscriptionAccess(CompanySubscriptionRepository subscriptions, ObjectProvider<PaymentGateway> gateway,
            Clock clock) {
        this.subscriptions = subscriptions;
        this.enforced = gateway.getIfAvailable() != null;
        this.clock = clock;
    }

    public boolean isReadOnly(Long companyId) {
        return enforced && subscriptions.findById(companyId)
            .map(s -> s.status(clock.instant()).blocksWrites()).orElse(false);
    }

    public boolean paymentsAvailable() {
        return enforced;
    }
}
