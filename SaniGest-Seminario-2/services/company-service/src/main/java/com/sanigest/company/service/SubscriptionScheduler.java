package com.sanigest.company.service;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Prueba inicial para las empresas que ya existían (al arrancar), renovaciones y avisos de vencimiento. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class SubscriptionScheduler {

    private final SubscriptionService service;
    private final SubscriptionBilling billing;

    public SubscriptionScheduler(SubscriptionService service, SubscriptionBilling billing) {
        this.service = service;
        this.billing = billing;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void backfillTrials() {
        service.companiesWithoutSubscription().forEach(service::backfillTrial);
    }

    @Scheduled(fixedDelayString = "${company.subscription.check-interval:1m}",
        initialDelayString = "${company.subscription.check-interval:1m}")
    public void renewDue() {
        billing.renewDue();
    }

    @Scheduled(fixedDelayString = "${company.subscription.check-interval:1m}",
        initialDelayString = "${company.subscription.check-interval:1m}")
    public void notifyDue() {
        billing.notifyDue();
    }
}
