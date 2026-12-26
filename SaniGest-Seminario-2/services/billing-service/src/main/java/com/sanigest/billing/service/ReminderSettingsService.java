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

/** Días en que cada empresa envía sus recordatorios automáticos, y hasta qué día se procesaron. */
@Service
public class ReminderSettingsService {

    private final ReminderSettingsRepository repository;
    private final Clock clock;

    public ReminderSettingsService(ReminderSettingsRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<Integer> days(long companyId) {
        return repository.findById(companyId).map(ReminderSettings::getDays).orElse(List.of());
    }

    /** @param days ya validados; vacío los desactiva */
    @Transactional
    public List<Integer> update(long companyId, List<Integer> days, UUID actorId, LocalDate today) {
        var settings = repository.findById(companyId).orElseGet(() -> new ReminderSettings(companyId));
        settings.change(days, actorId, today, clock.instant());
        return repository.save(settings).getDays();
    }

    @Transactional(readOnly = true)
    public List<Long> pending(LocalDate today) {
        return repository.findPending(today);
    }

    /** Días elegidos y último día procesado; vacío si se desactivaron. */
    public record Schedule(List<Integer> days, LocalDate checkedOn) {}

    @Transactional(readOnly = true)
    public Optional<Schedule> schedule(long companyId) {
        return repository.findById(companyId).filter(s -> !s.getDays().isEmpty())
            .map(s -> new Schedule(s.getDays(), s.getCheckedOn()));
    }

    @Transactional
    public void checked(long companyId, LocalDate day) {
        repository.findById(companyId).ifPresent(s -> s.checked(day));
    }
}
