package com.sanigest.purchasing.entity;

import com.sanigest.purchasing.entity.embeddable.Withholding;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;

import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Supplier payment of a document on credit (purchase, expense or asset). Immutable: it has no setters or version;
 * voiding is out of scope. It belongs to a single {@code companyId}: every query filters by it. The document's
 * balance is moved by {@link Purchase#applyPayment} in the same transaction.
 */
@Entity
@Table(name = "purchase_payments")
public class SupplierPayment {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Column(name = "purchase_id", nullable = false, updatable = false)
    private UUID purchaseId;

    /** Sequence per company ({@code PAG-000001}). */
    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    @Column(name = "payment_date", nullable = false, updatable = false)
    private LocalDate paymentDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private SupplierPaymentMethod method;

    /** Money account (Billing Service) it came out of; {@code null} in those recorded before it was requested. */
    @Column(name = "account_id", updatable = false)
    private UUID accountId;

    @Column(updatable = false, length = 50)
    private String reference;

    @Column(updatable = false, length = 500)
    private String notes;

    /** {@code null} if nothing was withheld ({@link #getWithholding}). */
    @Embedded
    private Withholding withholding;

    /** Record key; unique per company ({@code uk_purchase_payments_company_idempotency_key}). */
    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    /** Visible name of the author when recording (like the supplier's name in the purchase). */
    @Column(name = "created_by_name", nullable = false, updatable = false, length = 200)
    private String createdByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected SupplierPayment() {}

    public static SupplierPayment create(Purchase purchase, String number, BigDecimal amount, LocalDate paymentDate,
            SupplierPaymentMethod method, UUID accountId, String reference, String notes, UUID idempotencyKey,
            UUID createdBy, String createdByName, Withholding withholding) {
        var payment = new SupplierPayment();
        payment.id = UUID.randomUUID();
        payment.companyId = purchase.getCompanyId();
        payment.purchaseId = purchase.getId();
        payment.number = Objects.requireNonNull(number, "number");
        payment.amount = Objects.requireNonNull(amount, "amount");
        payment.paymentDate = Objects.requireNonNull(paymentDate, "paymentDate");
        payment.method = Objects.requireNonNull(method, "method");
        payment.accountId = Objects.requireNonNull(accountId, "accountId");
        payment.reference = reference;
        payment.notes = notes;
        payment.withholding = Objects.requireNonNull(withholding, "withholding");
        payment.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        payment.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        payment.createdByName = Objects.requireNonNull(createdByName, "createdByName");
        return payment;
    }

    @PrePersist
    void onCreate() {
        // PostgreSQL stores microseconds: that way the creation's response matches that of a later read.
        createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public UUID getPurchaseId() { return purchaseId; }
    public String getNumber() { return number; }
    /** What lowers the balance, with what was withheld. */
    public BigDecimal getAmount() { return amount; }
    /** Empty if nothing was withheld; never {@code null}. */
    public Withholding getWithholding() { return withholding == null ? new Withholding() : withholding; }
    /** The money the supplier received. */
    public BigDecimal getPaidOut() { return amount.subtract(getWithholding().getTotal()); }
    public LocalDate getPaymentDate() { return paymentDate; }
    public SupplierPaymentMethod getMethod() { return method; }
    public UUID getAccountId() { return accountId; }
    public String getReference() { return reference; }
    public String getNotes() { return notes; }
    public UUID getIdempotencyKey() { return idempotencyKey; }
    public UUID getCreatedBy() { return createdBy; }
    public String getCreatedByName() { return createdByName; }
    public Instant getCreatedAt() { return createdAt; }

    /** No amount, reference or notes. */
    @Override
    public String toString() {
        return "SupplierPayment[id=" + id + ", companyId=" + companyId + ", purchaseId=" + purchaseId + "]";
    }
}
