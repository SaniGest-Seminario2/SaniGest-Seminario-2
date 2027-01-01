package com.sanigest.billing.entity;

import com.sanigest.billing.entity.embeddable.It1Entries;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.time.YearMonth;
import java.util.UUID;

/** A company's IT-1 draft for a month: only what was entered by hand. The rest is calculated when it is queried. */
@Entity
@Table(name = "it1_drafts", uniqueConstraints = @UniqueConstraint(name = "uk_it1_drafts", columnNames = {"company_id", "month"}))
public class It1Draft {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    /** {@code YYYY-MM}. */
    @Column(nullable = false, updatable = false, length = 7)
    private String month;

    @Embedded
    private It1Entries entries;

    @Column(name = "updated_by", nullable = false)
    private UUID updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected It1Draft() {}

    public It1Draft(long companyId, YearMonth month) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.month = month.toString();
    }

    public void write(It1Entries values, UUID actorId, Instant now) {
        entries = values;
        updatedBy = actorId;
        updatedAt = now;
    }

    public It1Entries getEntries() { return entries; }
    public Instant getUpdatedAt() { return updatedAt; }
}
