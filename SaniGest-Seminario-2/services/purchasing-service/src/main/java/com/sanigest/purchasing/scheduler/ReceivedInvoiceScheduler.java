package com.sanigest.purchasing.scheduler;

import com.sanigest.purchasing.worker.ReceivedInvoiceResponder;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "purchasing.electronic", name = "sender-enabled", havingValue = "true", matchIfMissing = true)
public class ReceivedInvoiceScheduler {

    private final ReceivedInvoiceResponder responder;

    public ReceivedInvoiceScheduler(ReceivedInvoiceResponder responder) {
        this.responder = responder;
    }

    @Scheduled(fixedDelayString = "${purchasing.electronic.poll-interval:3s}")
    public void send() {
        responder.sendDue();
    }
}
