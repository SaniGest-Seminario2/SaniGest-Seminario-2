package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.RegisterPaymentCommand;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.policy.InvoiceCalculator;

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

    /** {@code null} solo si no entró dinero: todo el importe es retención. */
    @Enumerated(EnumType.STRING)
    @Column(updatable = false, length = 20)
    private PaymentMethod method;

    /** Lo que retuvo el cliente, incluido en {@code amount}; {@code null} si no retuvo. */
    @Column(name = "isr_withheld", updatable = false, precision = 18, scale = 2)
    private BigDecimal isrWithheld;

    @Column(name = "itbis_withheld", updatable = false, precision = 18, scale = 2)
    private BigDecimal itbisWithheld;

    /** Cuenta de dinero que lo recibió; {@code null} en los registrados antes de pedirla y si no entró dinero. */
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
        payment.fill(invoice, number, amount, paymentDate, reference, notes, idempotencyKey, createdBy, createdByName);
        payment.method = Objects.requireNonNull(method, "method");
        payment.accountId = Objects.requireNonNull(accountId, "accountId");
        return payment;
    }

    /** El de {@code command}, con lo que retuvo el cliente. */
    public static Payment create(Invoice invoice, String number, RegisterPaymentCommand command, UUID createdBy,
            String createdByName) {
        var payment = new Payment();
        payment.fill(invoice, number, command.amount(), command.paymentDate(), command.reference(), command.notes(),
            command.idempotencyKey(), createdBy, createdByName);
        if (!command.onlyWithheld()) {
            payment.method = Objects.requireNonNull(command.method(), "method");
            payment.accountId = Objects.requireNonNull(command.accountId(), "accountId");
        }
        payment.isrWithheld = positive(command.isrWithheld());
        payment.itbisWithheld = positive(command.itbisWithheld());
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

    private static BigDecimal positive(BigDecimal value) {
        return value.signum() > 0 ? InvoiceCalculator.round2(value) : null;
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
    public BigDecimal getIsrWithheld() { return isrWithheld == null ? InvoiceCalculator.ZERO : isrWithheld; }
    public BigDecimal getItbisWithheld() { return itbisWithheld == null ? InvoiceCalculator.ZERO : itbisWithheld; }
    /** El dinero que entró. */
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

    /** Sin importe, referencia ni notas. */
    @Override
    public String toString() {
        return "Payment[id=" + id + ", companyId=" + companyId + ", invoiceId=" + invoiceId + "]";
    }
}
