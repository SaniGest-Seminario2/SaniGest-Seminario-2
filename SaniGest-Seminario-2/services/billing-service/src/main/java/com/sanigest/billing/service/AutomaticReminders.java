package com.sanigest.billing.service;

import com.sanigest.billing.client.ReminderDirectoryClient;
import com.sanigest.billing.dtos.DueReminder;
import com.sanigest.billing.dtos.InvoiceMailing;
import com.sanigest.billing.dtos.InvoiceSender;

import java.time.LocalDate;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Sends a company's automatic reminders: one email per customer with the receivables that are due for one. It has no
 * user: it queries the sender and the customer's email with {@link ReminderDirectoryClient}, outside the transaction.
 */
@Component
public class AutomaticReminders {

    private static final Logger log = LoggerFactory.getLogger(AutomaticReminders.class);
    /** If the service was down, at most this many days are recovered: an older notice no longer makes sense. */
    static final int MAX_DAYS_BACK = 3;

    private final ReminderSettingsService settings;
    private final CollectionReminderService reminders;
    private final ReminderDirectoryClient directory;

    public AutomaticReminders(ReminderSettingsService settings, CollectionReminderService reminders,
            ReminderDirectoryClient directory) {
        this.settings = settings;
        this.reminders = reminders;
        this.directory = directory;
    }

    /** A customer that fails does not stop the others; the day stays pending and is retried without repeating the ones already sent. */
    public void process(long companyId, LocalDate today) {
        var schedule = settings.schedule(companyId).orElse(null);
        if (schedule == null || !schedule.checkedOn().isBefore(today)) return;
        var sender = directory.sender(companyId);
        if (sender.isEmpty()) {
            settings.checked(companyId, today);
            log.info("Recordatorios automáticos omitidos, el plan no los permite: companyId={}", companyId);
            return;
        }
        int emails = 0;
        int failed = 0;
        for (var due : reminders.due(companyId, schedule.days(), pendingDays(schedule.checkedOn(), today))) {
            try {
                if (send(companyId, due, sender.get(), today)) emails++;
            } catch (RuntimeException e) {
                failed++;
                log.error("No se pudo enviar el recordatorio automático: companyId={}, customerId={}, error={}", companyId,
                    due.customerId(), e.getClass().getSimpleName());
            }
        }
        if (failed == 0) settings.checked(companyId, today);
        if (emails + failed > 0) {
            log.info("Recordatorios automáticos: companyId={}, emails={}, failed={}", companyId, emails, failed);
        }
    }

    private boolean send(long companyId, DueReminder due, InvoiceSender sender, LocalDate today) {
        var email = directory.customerEmail(companyId, due.customerId());
        return email.isPresent() && reminders.sendAutomatic(companyId, due, new InvoiceMailing(email.get(), sender), today) > 0;
    }

    private static List<LocalDate> pendingDays(LocalDate checkedOn, LocalDate today) {
        var from = checkedOn.plusDays(1);
        var oldest = today.minusDays(MAX_DAYS_BACK);
        return (from.isBefore(oldest) ? oldest : from).datesUntil(today.plusDays(1)).toList();
    }
}
