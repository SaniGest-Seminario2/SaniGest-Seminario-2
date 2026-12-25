package com.sanigest.billing.entity;

import com.sanigest.billing.enums.PaymentMethod;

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
 * Cobro de una factura emitida a crédito. Inmutable: no tiene setters ni versión; la anulación
 * ({@code PAYMENTS_CANCEL}) queda fuera de alcance. Pertenece a un único {@code companyId}: toda consulta filtra por él.
 * El saldo de la factura lo mueve {@link Invoice#applyPayment} en la misma transacción.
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

    /** Correlativo por empresa ({@code REC-000001}). */
    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    @Column(name = "payment_date", nullable = false, updatable = false)
    private LocalDate paymentDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private PaymentMethod method;

    /** Cuenta de dinero que lo recibió; {@code null} en los registrados antes de pedirla. */
    @Column(name = "account_id", updatable = false)
    private UUID accountId;

    @Column(updatable = false, length = 50)
    private String reference;

    @Column(updatable = false, length = 500)
    private String notes;

    /** Clave del registro; única por empresa (índice en db/receivables.sql). */
    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    /** Nombre visible del autor al registrar (como el nombre del cliente en la factura). */
    @Column(name = "created_by_name", nullable = false, updatable = false, length = 200)
    private String createdByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Payment() {}

    public static Payment create(Invoice invoice, String number, BigDecimal amount, LocalDate paymentDate,
            PaymentMethod method, UUID accountId, String reference, String notes, UUID idempotencyKey,
            UUID createdBy, String createdByName) {
        var payment = new Payment();
        payment.id = UUID.randomUUID();
        payment.companyId = invoice.getCompanyId();
        payment.invoiceId = invoice.getId();
        payment.number = Objects.requireNonNull(number, "number");
        payment.amount = Objects.requireNonNull(amount, "amount");
        payment.paymentDate = Objects.requireNonNull(paymentDate, "paymentDate");
        payment.method = Objects.requireNonNull(method, "method");
        payment.accountId = Objects.requireNonNull(accountId, "accountId");
        payment.reference = reference;
        payment.notes = notes;
        payment.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        payment.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        payment.createdByName = Objects.requireNonNull(createdByName, "createdByName");
        return payment;
    }

    @PrePersist
    void onCreate() {
        // PostgreSQL guarda microsegundos: así la respuesta del alta coincide con la de una lectura posterior.
        createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public UUID getInvoiceId() { return invoiceId; }
    public String getNumber() { return number; }
    public BigDecimal getAmount() { return amount; }
    public LocalDate getPaymentDate() { return paymentDate; }
    public PaymentMethod getMethod() { return method; }
    public UUID getAccountId() { return accountId; }
    public String getReference() { return reference; }
    public String getNotes() { return notes; }
    public UUID getIdempotencyKey() { return idempotencyKey; }
    public UUID getCreatedBy() { return createdBy; }
    public String getCreatedByName() { return createdByName; }
    public Instant getCreatedAt() { return createdAt; }

    /** Sin importe, referencia ni notas. */
    @Override
    public String toString() {
        return "Payment[id=" + id + ", companyId=" + companyId + ", invoiceId=" + invoiceId + "]";
    }
}
