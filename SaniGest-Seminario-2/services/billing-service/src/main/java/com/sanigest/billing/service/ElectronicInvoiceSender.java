package com.sanigest.billing.service;

import com.sanigest.billing.config.ElectronicInvoicing;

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
            service.due(BATCH).forEach(this::send);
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
            var result = document.trackId() == null ? provider.submit(document) : provider.status(document);
            service.record(invoiceId, result);
            log.info("Factura electrónica {}: {}", invoiceId, result.status());
        } catch (RuntimeException e) {
            // Without the message: a real provider's could contain fiscal data.
            log.warn("Factura electrónica {} sin respuesta: {}", invoiceId, e.getClass().getSimpleName());
            postpone(invoiceId);
        }
    }

    private void postpone(UUID invoiceId) {
        try {
            service.postpone(invoiceId);
        } catch (RuntimeException e) {
            // The attempt's reservation expires on its own and it is retried.
            log.warn("No se pudo reprogramar la factura electrónica {}: {}", invoiceId, e.getClass().getSimpleName());
        }
    }
}
