package com.sanigest.billing.worker;

import java.util.UUID;

import com.sanigest.billing.client.provider.ElectronicInvoicing;
import com.sanigest.billing.service.VoidedRangeService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Reports the voided electronic ranges to the DGII. A failure does not stop the others. */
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
            service.findDue(BATCH).forEach(this::send);
        }
    }

    private void send(UUID id) {
        try {
            var range = service.claim(id);
            if (range.isPresent()) {
                var result = electronic.provider().voidRange(range.get());
                service.record(id, result);
                log.info("Range voiding {}: {}", id, result.status());
            }
        } catch (RuntimeException exception) {
            log.warn("Range voiding {} without response: {}", id, exception.getClass().getSimpleName());
            postponeDelivery(id);
        }
    }

    private void postponeDelivery(UUID id) {
        try {
            service.postponeDelivery(id);
        } catch (RuntimeException exception) {
            // The attempt's reservation expires on its own and it is retried.
            log.warn("Could not reschedule the voiding {}: {}", id, exception.getClass().getSimpleName());
        }
    }
}
