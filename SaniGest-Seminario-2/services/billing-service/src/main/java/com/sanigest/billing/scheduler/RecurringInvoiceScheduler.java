package com.sanigest.billing.scheduler;

import com.sanigest.billing.service.RecurringInvoiceService;
import com.sanigest.billing.utils.time.BusinessCalendar;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Creates the drafts of the recurring invoices whose date has come. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "billing.recurring", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RecurringInvoiceScheduler {

    private static final Logger log = LoggerFactory.getLogger(RecurringInvoiceScheduler.class);
    public static final int BATCH = 200;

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

    /** One that fails does not stop the others: it is retried in the next round. */
    private void createDrafts(UUID id) {
        try {
            while (service.createDueDraft(id, calendar.today())) {
                log.info("Recurring invoice draft created: recurringInvoiceId={}", id);
            }
        } catch (RuntimeException exception) {
            log.error("Could not create the draft: recurringInvoiceId={}, error={}", id,
                exception.getClass().getSimpleName());
        }
    }
}
