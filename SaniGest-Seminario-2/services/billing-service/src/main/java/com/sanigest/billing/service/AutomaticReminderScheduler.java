package com.sanigest.billing.service;

import com.sanigest.billing.config.BusinessCalendar;

import java.time.LocalTime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Una vez al día por empresa, a partir de {@code billing.reminders.send-from} (hora dominicana). */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "billing.reminders", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AutomaticReminderScheduler {

    private static final Logger log = LoggerFactory.getLogger(AutomaticReminderScheduler.class);

    private final ReminderSettingsService settings;
    private final AutomaticReminders reminders;
    private final BusinessCalendar calendar;
    private final LocalTime sendFrom;

    public AutomaticReminderScheduler(ReminderSettingsService settings, AutomaticReminders reminders, BusinessCalendar calendar,
            @Value("${billing.reminders.send-from:08:00}") String sendFrom) {
        this.settings = settings;
        this.reminders = reminders;
        this.calendar = calendar;
        this.sendFrom = LocalTime.parse(sendFrom);
    }

    @Scheduled(fixedDelayString = "${billing.reminders.check-interval:5m}",
        initialDelayString = "${billing.reminders.check-interval:5m}")
    public void sendDue() {
        if (calendar.time().isBefore(sendFrom)) return;
        var today = calendar.today();
        for (long companyId : settings.pending(today)) {
            try {
                reminders.process(companyId, today);
            } catch (RuntimeException e) {
                log.error("Recordatorios automáticos sin procesar: companyId={}, error={}", companyId, e.getClass().getSimpleName());
            }
        }
    }
}
