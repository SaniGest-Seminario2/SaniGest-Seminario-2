package com.sanigest.billing.service;

import com.sanigest.billing.entity.ReminderSettings;
import com.sanigest.billing.repository.ReminderSettingsRepository;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Days on which each company sends its automatic reminders, and up to which day they were processed. */
@Service
public class ReminderSettingsService {

    private final ReminderSettingsRepository repository;
    private final Clock clock;

    public ReminderSettingsService(ReminderSettingsRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<Integer> getReminderDays(long companyId) {
        return repository.findById(companyId).map(ReminderSettings::getDays).orElse(List.of());
    }

    /** @param days already validated; empty turns them off */
    @Transactional
    public List<Integer> update(long companyId, List<Integer> days, UUID actorId, LocalDate today) {
        var settings = repository.findById(companyId).orElseGet(() -> new ReminderSettings(companyId));
        settings.change(days, actorId, today, clock.instant());
        return repository.save(settings).getDays();
    }

    @Transactional(readOnly = true)
    public List<Long> findPendingCompanies(LocalDate today) {
        return repository.findPending(today);
    }

    /** Chosen days and last processed day; empty if they were turned off. */
    public record Schedule(List<Integer> days, LocalDate checkedOn) {}

    @Transactional(readOnly = true)
    public Optional<Schedule> schedule(long companyId) {
        return repository.findById(companyId).filter(reminderSettings -> !reminderSettings.getDays().isEmpty())
            .map(reminderSettings -> new Schedule(reminderSettings.getDays(), reminderSettings.getCheckedOn()));
    }

    @Transactional
    public void markChecked(long companyId, LocalDate day) {
        repository.findById(companyId).ifPresent(reminderSettings -> reminderSettings.markChecked(day));
    }
}
