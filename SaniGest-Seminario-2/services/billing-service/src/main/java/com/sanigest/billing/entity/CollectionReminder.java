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
 * Una cuenta por cobrar que se le recordó por correo al cliente un día. Una por cuenta y día (índice único en
 * db/receivables.sql). No guarda el correo del cliente.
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

    /** Fecha de negocio. */
    @Column(name = "sent_on", nullable = false, updatable = false)
    private LocalDate sentOn;

    /** {@code null} si fue automático. */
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
