package com.sanigest.billing.worker;

import com.sanigest.billing.client.provider.ElectronicInvoicing;
import com.sanigest.billing.service.ElectronicInvoiceService;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Sends pending invoices to the DGII and queries the ones left in process. A failure does not stop the others. */
@Component
public class ElectronicInvoiceSender {

    private static final Logger log = LoggerFactory.getLogger(ElectronicInvoiceSender.class);
    private static final int BATCH = 20;

    private final ElectronicInvoiceService service;
    private final ElectronicInvoicing electronic;

    public ElectronicInvoiceSender(ElectronicInvoiceService service, ElectronicInvoicing electronic) {
        this.service = service;
        this.electronic = electronic;
    }

    public void sendDue() {
        if (electronic.available()) {
            service.findDue(BATCH).forEach(this::send);
        }
    }

    private void send(UUID invoiceId) {
        try {
            var claimed = service.claim(invoiceId);
            if (claimed.isEmpty()) {
                return;
            }
            var document = claimed.get();
            var provider = electronic.provider();
            var result = document.trackId() == null ? provider.submit(document) : provider.checkStatus(document);
            service.record(invoiceId, result);
            log.info("Electronic invoice {}: {}", invoiceId, result.status());
        } catch (RuntimeException exception) {
            // Without the message: a real provider's could contain fiscal data.
            log.warn("Electronic invoice {} without response: {}", invoiceId, exception.getClass().getSimpleName());
            postponeDelivery(invoiceId);
        }
    }

    private void postponeDelivery(UUID invoiceId) {
        try {
            service.postponeDelivery(invoiceId);
        } catch (RuntimeException exception) {
            // The attempt's reservation expires on its own and it is retried.
            log.warn("Could not reschedule the electronic invoice {}: {}", invoiceId,
                exception.getClass().getSimpleName());
        }
    }
}
