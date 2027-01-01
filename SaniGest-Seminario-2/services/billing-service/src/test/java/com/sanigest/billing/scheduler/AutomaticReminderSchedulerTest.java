package com.sanigest.billing.scheduler;

import static org.mockito.Mockito.*;

import com.sanigest.billing.service.AutomaticReminderService;
import com.sanigest.billing.service.ReminderSettingsService;
import com.sanigest.billing.utils.time.BusinessCalendar;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

/** From the configured hour on, in Dominican time (UTC−4), and without one company stopping the others. */
class AutomaticReminderSchedulerTest {

    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");

    private final ReminderSettingsService settings = mock(ReminderSettingsService.class);
    private final AutomaticReminderService reminders = mock(AutomaticReminderService.class);

    private void runAt(String utc) {
        new AutomaticReminderScheduler(settings, reminders,
            new BusinessCalendar(Clock.fixed(Instant.parse(utc), ZoneOffset.UTC)), "08:00").sendDue();
    }

    @Test
    void waitsForTheHour() {
        runAt("2027-01-25T11:59:00Z");
        verifyNoInteractions(settings, reminders);
    }

    @Test
    void oneCompanyDoesNotStopTheOthers() {
        when(settings.findPendingCompanies(TODAY)).thenReturn(List.of(10L, 11L));
        doThrow(new IllegalStateException()).when(reminders).sendDueReminders(10, TODAY);
        runAt("2027-01-25T12:00:00Z");
        verify(reminders).sendDueReminders(11, TODAY);
    }
}
