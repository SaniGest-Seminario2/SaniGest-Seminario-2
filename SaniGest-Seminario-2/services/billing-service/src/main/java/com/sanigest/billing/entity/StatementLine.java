package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.command.StatementRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Line of a bank's statement, exactly as the company imported it. It is not a movement: it does not count in any balance.
 * Unique per account, date, amount, texts and {@code occurrence} ({@code uk_bank_statement_lines}).
 */
@Entity
@Table(name = "bank_statement_lines")
public class StatementLine {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "line_date", nullable = false, updatable = false)
    private LocalDate date;

    @Column(nullable = false, updatable = false, length = 200)
    private String description;

    /** {@code ""} if the bank does not provide it. */
    @Column(nullable = false, updatable = false, length = 50)
    private String reference;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, updatable = false)
    private int occurrence;

    @Column(name = "imported_by", nullable = false, updatable = false)
    private UUID importedBy;

    @Column(name = "imported_at", nullable = false, updatable = false)
    private Instant importedAt;

    @Column(name = "reconciled_by_name", length = 200)
    private String reconciledByName;

    /** {@code null} while it is pending. */
    @Column(name = "reconciled_at")
    private Instant reconciledAt;

    protected StatementLine() {}

    public StatementLine(long companyId, UUID accountId, StatementRow row, UUID importedBy, Instant now) {
        this.id = UUID.randomUUID();
        this.companyId = companyId;
        this.accountId = accountId;
        this.date = row.date();
        this.description = row.description();
        this.reference = row.reference();
        this.amount = row.amount();
        this.occurrence = row.occurrence();
        this.importedBy = importedBy;
        this.importedAt = now.truncatedTo(ChronoUnit.MICROS);
    }

    public void reconcile(String actorName, Instant now) {
        reconciledByName = actorName;
        reconciledAt = now.truncatedTo(ChronoUnit.MICROS);
    }

    public void undo() {
        reconciledByName = null;
        reconciledAt = null;
    }

    /** The same things that distinguish the line in the database. */
    public StatementRow toRow() {
        return new StatementRow(date, description, reference, amount, occurrence);
    }

    public UUID getId() { return id; }
    public LocalDate getDate() { return date; }
    public String getDescription() { return description; }
    public String getReference() { return reference; }
    public BigDecimal getAmount() { return amount; }
    public boolean isReconciled() { return reconciledAt != null; }
    public String getReconciledByName() { return reconciledByName; }
    public Instant getReconciledAt() { return reconciledAt; }

    /** No texts or amount. */
    @Override
    public String toString() {
        return "StatementLine[id=" + id + ", companyId=" + companyId + "]";
    }
}
