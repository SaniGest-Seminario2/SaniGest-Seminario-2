package com.sanigest.billing.scheduler;

import com.sanigest.billing.worker.ElectronicInvoiceSender;
import com.sanigest.billing.worker.VoidedRangeSender;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "billing.electronic", name = "sender-enabled", havingValue = "true", matchIfMissing = true)
public class ElectronicInvoiceScheduler {

    private final ElectronicInvoiceSender sender;
    private final VoidedRangeSender voids;

    public ElectronicInvoiceScheduler(ElectronicInvoiceSender sender, VoidedRangeSender voids) {
        this.sender = sender;
        this.voids = voids;
    }

    @Scheduled(fixedDelayString = "${billing.electronic.poll-interval:3s}")
    public void send() {
        sender.sendDue();
        voids.sendDue();
    }
}
