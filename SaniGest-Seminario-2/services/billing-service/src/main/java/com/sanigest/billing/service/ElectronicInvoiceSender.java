package com.sanigest.billing.service;

import com.sanigest.billing.config.ElectronicInvoicing;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Envía a la DGII las facturas pendientes y consulta las que quedaron en proceso. Un fallo no detiene a las demás. */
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
            // Sin el mensaje: el de un proveedor real podría traer datos fiscales.
            log.warn("Factura electrónica {} sin respuesta: {}", invoiceId, e.getClass().getSimpleName());
            postpone(invoiceId);
        }
    }

    private void postpone(UUID invoiceId) {
        try {
            service.postpone(invoiceId);
        } catch (RuntimeException e) {
            // La reserva del intento caduca sola y se reintenta.
            log.warn("No se pudo reprogramar la factura electrónica {}: {}", invoiceId, e.getClass().getSimpleName());
        }
    }
}
