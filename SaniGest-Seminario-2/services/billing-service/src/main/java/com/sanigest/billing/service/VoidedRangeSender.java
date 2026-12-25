package com.sanigest.billing.service;

import java.util.UUID;

import com.sanigest.billing.config.ElectronicInvoicing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Comunica a la DGII los rangos electrónicos anulados. Un fallo no detiene a los demás. */
@Component
public class VoidedRangeSender {

    private static final Logger log = LoggerFactory.getLogger(VoidedRangeSender.class);
    private static final int BATCH = 20;

    private final VoidedRangeService service;
    private final ElectronicInvoicing electronic;

    public VoidedRangeSender(VoidedRangeService service, ElectronicInvoicing electronic) {
        this.service = service;
        this.electronic = electronic;
    }

    public void sendDue() {
        if (electronic.available()) {
            service.due(BATCH).forEach(this::send);
        }
    }

    private void send(UUID id) {
        try {
            var range = service.claim(id);
            if (range.isPresent()) {
                var result = electronic.provider().voidRange(range.get());
                service.record(id, result);
                log.info("Anulación de rango {}: {}", id, result.status());
            }
        } catch (RuntimeException e) {
            log.warn("Anulación de rango {} sin respuesta: {}", id, e.getClass().getSimpleName());
            postpone(id);
        }
    }

    private void postpone(UUID id) {
        try {
            service.postpone(id);
        } catch (RuntimeException e) {
            // La reserva del intento caduca sola y se reintenta.
            log.warn("No se pudo reprogramar la anulación {}: {}", id, e.getClass().getSimpleName());
        }
    }
}
