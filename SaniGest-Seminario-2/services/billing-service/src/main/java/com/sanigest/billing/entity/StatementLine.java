package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.StatementRow;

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
 * Línea del estado de cuenta de un banco, tal como la importó la empresa. No es un movimiento: no cuenta en ningún saldo.
 * Única por cuenta, fecha, importe, textos y {@code occurrence} (db/reconciliation.sql).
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

    /** {@code ""} si el banco no la da. */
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

    /** {@code null} mientras está pendiente. */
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

    /** Lo mismo que distingue a la línea en la base. */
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

    /** Sin textos ni importe. */
    @Override
    public String toString() {
        return "StatementLine[id=" + id + ", companyId=" + companyId + "]";
    }
}
