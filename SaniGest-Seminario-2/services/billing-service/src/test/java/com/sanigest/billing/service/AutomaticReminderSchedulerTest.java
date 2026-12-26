package com.sanigest.billing.service;

import static org.mockito.Mockito.*;

import com.sanigest.billing.config.BusinessCalendar;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

/** A partir de la hora configurada, en hora dominicana (UTC−4), y sin que una empresa detenga a las demás. */
class AutomaticReminderSchedulerTest {

    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");

    private final ReminderSettingsService settings = mock(ReminderSettingsService.class);
    private final AutomaticReminders reminders = mock(AutomaticReminders.class);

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
        when(settings.pending(TODAY)).thenReturn(List.of(10L, 11L));
        doThrow(new IllegalStateException()).when(reminders).process(10, TODAY);
        runAt("2027-01-25T12:00:00Z");
        verify(reminders).process(11, TODAY);
    }
}
