package com.sanigest.company.scheduler;

import com.sanigest.company.service.SubscriptionBillingService;
import com.sanigest.company.service.SubscriptionService;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Initial trial for the companies that already existed (on startup), renewals and expiry notices. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class SubscriptionScheduler {

    private final SubscriptionService service;
    private final SubscriptionBillingService billing;

    public SubscriptionScheduler(SubscriptionService service, SubscriptionBillingService billing) {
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
