package com.sanigest.billing.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A receivable the customer was reminded of by email on a given day. One per receivable and day (unique index
 * {@code uk_collection_reminders_invoice_day}). It does not store the customer's email.
 */
@Entity
@Table(name = "collection_reminders")
public class CollectionReminder {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    /** Business date. */
    @Column(name = "sent_on", nullable = false, updatable = false)
    private LocalDate sentOn;

    /** {@code null} if it was automatic. */
    @Column(name = "sent_by", updatable = false)
    private UUID sentBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CollectionReminder() {}

    public CollectionReminder(Invoice invoice, LocalDate sentOn, UUID sentBy, Instant createdAt) {
        this.companyId = invoice.getCompanyId();
        this.invoiceId = invoice.getId();
        this.sentOn = sentOn;
        this.sentBy = sentBy;
        this.createdAt = createdAt;
    }

    public UUID getInvoiceId() { return invoiceId; }
    public LocalDate getSentOn() { return sentOn; }
}
