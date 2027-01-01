package com.sanigest.billing.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** When a company sends its automatic payment reminders. One row per company; without a row or days, none. */
@Entity
@Table(name = "reminder_settings")
public class ReminderSettings {

    /** Days relative to the due date that can be chosen: negative ones, before it is due. */
    public static final List<Integer> ALLOWED_DAYS = List.of(-3, 0, 3, 7, 15, 30);

    @Id
    @Column(name = "company_id")
    private long companyId;

    /** Comma-separated and sorted ({@code "-3,0,7"}); empty = off. */
    @Column(nullable = false, length = 40)
    private String days;

    /** Last day (business date) already processed. */
    @Column(name = "checked_on", nullable = false)
    private LocalDate checkedOn;

    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ReminderSettings() {}

    public ReminderSettings(long companyId) {
        this.companyId = companyId;
        this.days = "";
    }

    /** When turned on they start the next day: saving never sends emails on the spot. */
    public void change(List<Integer> newDays, UUID actorId, LocalDate today, Instant now) {
        if (days.isEmpty() || checkedOn == null) checkedOn = today;
        days = newDays.stream().distinct().sorted().map(String::valueOf).collect(Collectors.joining(","));
        updatedBy = actorId;
        updatedAt = now;
    }

    public void markChecked(LocalDate day) {
        checkedOn = day;
    }

    public long getCompanyId() { return companyId; }
    public LocalDate getCheckedOn() { return checkedOn; }

    public List<Integer> getDays() {
        return days.isEmpty() ? List.of() : Arrays.stream(days.split(",")).map(Integer::valueOf).toList();
    }
}
