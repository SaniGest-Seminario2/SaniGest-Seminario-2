package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;

import jakarta.persistence.Column;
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
 * Collection of an invoice issued on credit. Immutable: it has no setters or version; voiding is
 * out of scope. It belongs to a single {@code companyId}: every query filters by it.
 * {@link Invoice#applyPayment} moves the invoice's balance in the same transaction.
 */
@Entity
@Table(name = "invoice_payments")
public class Payment {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    /** Sequential per company ({@code REC-000001}). */
    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    @Column(name = "payment_date", nullable = false, updatable = false)
    private LocalDate paymentDate;

    /** {@code null} only if no money came in: the whole amount is withholding. */
    @Enumerated(EnumType.STRING)
    @Column(updatable = false, length = 20)
    private PaymentMethod method;

    /** What the customer withheld, included in {@code amount}; {@code null} if they withheld nothing. */
    @Column(name = "isr_withheld", updatable = false, precision = 18, scale = 2)
    private BigDecimal isrWithheld;

    @Column(name = "itbis_withheld", updatable = false, precision = 18, scale = 2)
    private BigDecimal itbisWithheld;

    /** Money account that received it; {@code null} in those recorded before it was requested and if no money came in. */
    @Column(name = "account_id", updatable = false)
    private UUID accountId;

    @Column(updatable = false, length = 50)
    private String reference;

    @Column(updatable = false, length = 500)
    private String notes;

    /** Record key; unique per company ({@code uk_invoice_payments_company_idempotency_key}). */
    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    /** Author's display name when recording (like the customer's name on the invoice). */
    @Column(name = "created_by_name", nullable = false, updatable = false, length = 200)
    private String createdByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Payment() {}

    public static Payment create(Invoice invoice, String number, BigDecimal amount, LocalDate paymentDate,
            PaymentMethod method, UUID accountId, String reference, String notes, UUID idempotencyKey,
            UUID createdBy, String createdByName) {
        var payment = new Payment();
        payment.fill(invoice, number, amount, paymentDate, reference, notes, idempotencyKey, createdBy, createdByName);
        payment.method = Objects.requireNonNull(method, "method");
        payment.accountId = Objects.requireNonNull(accountId, "accountId");
        return payment;
    }

    /** That of {@code command}, with what the customer withheld. */
    public static Payment create(Invoice invoice, String number, RegisterPaymentCommand command, UUID createdBy,
            String createdByName) {
        var payment = new Payment();
        payment.fill(invoice, number, command.amount(), command.paymentDate(), command.reference(), command.notes(),
            command.idempotencyKey(), createdBy, createdByName);
        if (!command.onlyWithheld()) {
            payment.method = Objects.requireNonNull(command.method(), "method");
            payment.accountId = Objects.requireNonNull(command.accountId(), "accountId");
        }
        payment.isrWithheld = requirePositive(command.isrWithheld());
        payment.itbisWithheld = requirePositive(command.itbisWithheld());
        return payment;
    }

    private void fill(Invoice invoice, String number, BigDecimal amount, LocalDate paymentDate, String reference,
            String notes, UUID idempotencyKey, UUID createdBy, String createdByName) {
        id = UUID.randomUUID();
        companyId = invoice.getCompanyId();
        invoiceId = invoice.getId();
        this.number = Objects.requireNonNull(number, "number");
        this.amount = Objects.requireNonNull(amount, "amount");
        this.paymentDate = Objects.requireNonNull(paymentDate, "paymentDate");
        this.reference = reference;
        this.notes = notes;
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        this.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        this.createdByName = Objects.requireNonNull(createdByName, "createdByName");
    }

    private static BigDecimal requirePositive(BigDecimal value) {
        return value.signum() > 0 ? InvoiceCalculator.roundToCents(value) : null;
    }

    @PrePersist
    void onCreate() {
        // PostgreSQL stores microseconds: that way the creation's response matches that of a later read.
        createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public UUID getInvoiceId() { return invoiceId; }
    public String getNumber() { return number; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getIsrWithheld() { return isrWithheld == null ? InvoiceCalculator.ZERO : isrWithheld; }
    public BigDecimal getItbisWithheld() { return itbisWithheld == null ? InvoiceCalculator.ZERO : itbisWithheld; }
    /** The money that came in. */
    public BigDecimal getReceived() { return amount.subtract(getIsrWithheld()).subtract(getItbisWithheld()); }
    public LocalDate getPaymentDate() { return paymentDate; }
    public PaymentMethod getMethod() { return method; }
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
        return "Payment[id=" + id + ", companyId=" + companyId + ", invoiceId=" + invoiceId + "]";
    }
}
