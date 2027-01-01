package com.sanigest.purchasing.worker;

import com.sanigest.purchasing.client.provider.ElectronicReception;
import com.sanigest.purchasing.service.ReceivedInvoiceService;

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
            log.info("Answer to the received invoice {} sent: {}", id, invoice.get().getStatus());
        } catch (RuntimeException exception) {
            log.warn("Answer to the received invoice {} not sent: {}", id, exception.getClass().getSimpleName());
            postponeResponse(id);
        }
    }

    private void postponeResponse(UUID id) {
        try {
            service.postponeResponse(id);
        } catch (RuntimeException exception) {
            // The attempt's reservation expires on its own and it is retried.
            log.warn("Could not reschedule the answer {}: {}", id, exception.getClass().getSimpleName());
        }
    }
}
