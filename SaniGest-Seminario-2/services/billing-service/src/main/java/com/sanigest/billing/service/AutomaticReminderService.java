package com.sanigest.billing.service;

import com.sanigest.billing.client.ReminderDirectoryClient;
import com.sanigest.billing.dtos.integration.InvoiceMailing;
import com.sanigest.billing.dtos.integration.InvoiceSender;
import com.sanigest.billing.dtos.view.DueReminder;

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
public class AutomaticReminderService {

    private static final Logger log = LoggerFactory.getLogger(AutomaticReminderService.class);
    /** If the service was down, at most this many days are recovered: an older notice no longer makes sense. */
    static final int MAX_DAYS_BACK = 3;

    private final ReminderSettingsService settings;
    private final CollectionReminderService reminders;
    private final ReminderDirectoryClient directory;

    public AutomaticReminderService(ReminderSettingsService settings, CollectionReminderService reminders,
            ReminderDirectoryClient directory) {
        this.settings = settings;
        this.reminders = reminders;
        this.directory = directory;
    }

    /** A customer that fails does not stop the others; the day stays pending and is retried without repeating the ones already sent. */
    public void sendDueReminders(long companyId, LocalDate today) {
        var schedule = settings.schedule(companyId).orElse(null);
        if (schedule == null || !schedule.checkedOn().isBefore(today)) return;
        var sender = directory.findSender(companyId);
        if (sender.isEmpty()) {
            settings.markChecked(companyId, today);
            log.info("Automatic reminders skipped, the plan does not allow them: companyId={}", companyId);
            return;
        }
        int emails = 0;
        int failed = 0;
        for (var due : reminders.findDueReminders(companyId, schedule.days(),
            pendingDays(schedule.checkedOn(), today))) {
            try {
                if (send(companyId, due, sender.get(), today)) emails++;
            } catch (RuntimeException exception) {
                failed++;
                log.error("Could not send the automatic reminder: companyId={}, customerId={}, error={}", companyId,
                    due.customerId(), exception.getClass().getSimpleName());
            }
        }
        if (failed == 0) settings.markChecked(companyId, today);
        if (emails + failed > 0) {
            log.info("Automatic reminders: companyId={}, emails={}, failed={}", companyId, emails, failed);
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
