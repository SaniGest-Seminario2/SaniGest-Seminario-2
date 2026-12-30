package com.sanigest.purchasing.service;

import com.sanigest.purchasing.config.ElectronicReception;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Communicates the pending approvals and rejections. One failure does not stop the others: it is retried after a minute. */
@Component
public class ReceivedInvoiceResponder {

    private static final Logger log = LoggerFactory.getLogger(ReceivedInvoiceResponder.class);
    private static final int BATCH = 20;

    private final ReceivedInvoiceService service;
    private final ElectronicReception reception;

    public ReceivedInvoiceResponder(ReceivedInvoiceService service, ElectronicReception reception) {
        this.service = service;
        this.reception = reception;
    }

    public void sendDue() {
        if (reception.available()) service.dueResponses(BATCH).forEach(this::send);
    }

    private void send(UUID id) {
        try {
            var invoice = service.claimResponse(id);
            if (invoice.isEmpty()) return;
            reception.provider().respond(invoice.get());
            service.responseSent(id);
            log.info("Respuesta de la factura recibida {} enviada: {}", id, invoice.get().getStatus());
        } catch (RuntimeException e) {
            log.warn("Respuesta de la factura recibida {} sin enviar: {}", id, e.getClass().getSimpleName());
            postpone(id);
        }
    }

    private void postpone(UUID id) {
        try {
            service.postponeResponse(id);
        } catch (RuntimeException e) {
            // The attempt's reservation expires on its own and it is retried.
            log.warn("No se pudo reprogramar la respuesta {}: {}", id, e.getClass().getSimpleName());
        }
    }
}
