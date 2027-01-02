package com.sanigest.billing.entity;

import com.sanigest.billing.enums.type.PaymentMethod;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Register collection ({@code RCJ-000001}): what was received in a shift for an invoice, with its payment methods.
 * Immutable. Each method that applied an amount points to the invoice payment ({@link Payment}) it created in the same
 * transaction.
 */
@Entity
@Table(name = "cash_collections")
public class CashCollection {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Column(name = "session_id", nullable = false, updatable = false)
    private UUID sessionId;

    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    /** Copies at collection time (like the customer on the invoice). */
    @Column(name = "invoice_number", nullable = false, updatable = false, length = 20)
    private String invoiceNumber;

    @Column(name = "customer_name", nullable = false, updatable = false, length = 200)
    private String customerName;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal received;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal applied;

    @Column(name = "change_given", nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal change;

    @Column(updatable = false, length = 500)
    private String notes;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "cash_collection_tenders", joinColumns = @JoinColumn(name = "collection_id"))
    @OrderColumn(name = "position")
    private List<Tender> tenders = new ArrayList<>();

    protected CashCollection() {}

    public static CashCollection create(CashSession session, Invoice invoice, String number, BigDecimal received,
            BigDecimal applied, BigDecimal change, List<Tender> tenders, String notes, UUID idempotencyKey,
            UUID createdBy) {
        var collection = new CashCollection();
        collection.id = UUID.randomUUID();
        collection.companyId = session.getCompanyId();
        collection.sessionId = session.getId();
        collection.number = Objects.requireNonNull(number, "number");
        collection.invoiceId = invoice.getId();
        collection.invoiceNumber = invoice.getNumber();
        collection.customerName = invoice.getCustomerName();
        collection.received = received;
        collection.applied = applied;
        collection.change = change;
        collection.tenders.addAll(tenders);
        collection.notes = notes;
        collection.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        collection.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        return collection;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public UUID getSessionId() { return sessionId; }
    public String getNumber() { return number; }
    public UUID getInvoiceId() { return invoiceId; }
    public String getInvoiceNumber() { return invoiceNumber; }
    public String getCustomerName() { return customerName; }
    public BigDecimal getReceived() { return received; }
    public BigDecimal getApplied() { return applied; }
    public BigDecimal getChange() { return change; }
    public String getNotes() { return notes; }
    public UUID getIdempotencyKey() { return idempotencyKey; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public List<Tender> getTenders() { return List.copyOf(tenders); }

    /** No amounts or notes. */
    @Override
    public String toString() {
        return "CashCollection[id=" + id + ", companyId=" + companyId + ", sessionId=" + sessionId + "]";
    }

    /** A payment method: what was received and, if it applied an amount, the invoice payment it created. */
    @Embeddable
    public static class Tender {

        @Enumerated(EnumType.STRING)
        @Column(nullable = false, length = 20)
        private PaymentMethod method;

        @Column(nullable = false, precision = 18, scale = 2)
        private BigDecimal amount;

        @Column(length = 50)
        private String reference;

        @Column(name = "payment_id")
        private UUID paymentId;

        protected Tender() {}

        public Tender(PaymentMethod method, BigDecimal amount, String reference, UUID paymentId) {
            this.method = Objects.requireNonNull(method, "method");
            this.amount = Objects.requireNonNull(amount, "amount");
            this.reference = reference;
            this.paymentId = paymentId;
        }

        public PaymentMethod getMethod() { return method; }
        public BigDecimal getAmount() { return amount; }
        public String getReference() { return reference; }
        public UUID getPaymentId() { return paymentId; }
    }
}
