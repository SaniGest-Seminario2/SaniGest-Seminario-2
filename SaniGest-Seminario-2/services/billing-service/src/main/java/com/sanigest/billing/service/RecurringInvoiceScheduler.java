package com.sanigest.billing.service;

import com.sanigest.billing.config.BusinessCalendar;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Crea los borradores de las facturas recurrentes cuya fecha llegó. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "billing.recurring", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RecurringInvoiceScheduler {

    private static final Logger log = LoggerFactory.getLogger(RecurringInvoiceScheduler.class);
    static final int BATCH = 200;

    private final RecurringInvoiceService service;
    private final BusinessCalendar calendar;

    public RecurringInvoiceScheduler(RecurringInvoiceService service, BusinessCalendar calendar) {
        this.service = service;
        this.calendar = calendar;
    }

    @Scheduled(fixedDelayString = "${billing.recurring.check-interval:1m}",
        initialDelayString = "${billing.recurring.check-interval:1m}")
    public void createDueDrafts() {
        service.dueIds(calendar.today(), BATCH).forEach(this::createDrafts);
    }

    /** Una que falla no detiene a las demás: se reintenta en la siguiente vuelta. */
    private void createDrafts(UUID id) {
        try {
            while (service.createDueDraft(id, calendar.today())) {
                log.info("Borrador de factura recurrente creado: recurringInvoiceId={}", id);
            }
        } catch (RuntimeException e) {
            log.error("No se pudo crear el borrador: recurringInvoiceId={}, error={}", id, e.getClass().getSimpleName());
        }
    }
}
