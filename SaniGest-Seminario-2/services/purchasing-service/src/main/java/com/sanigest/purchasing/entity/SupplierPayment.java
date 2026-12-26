package com.sanigest.purchasing.entity;

import com.sanigest.purchasing.enums.SupplierPaymentMethod;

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
 * Pago a proveedor de un registro a crédito (compra, gasto o activo). Inmutable: no tiene setters ni versión; la
 * anulación queda fuera de alcance. Pertenece a un único {@code companyId}: toda consulta filtra por él. El saldo del
 * registro lo mueve {@link Purchase#applyPayment} en la misma transacción.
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

    /** Correlativo por empresa ({@code PAG-000001}). */
    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    @Column(name = "payment_date", nullable = false, updatable = false)
    private LocalDate paymentDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private SupplierPaymentMethod method;

    /** Cuenta de dinero (Billing Service) de la que salió; {@code null} en los registrados antes de pedirla. */
    @Column(name = "account_id", updatable = false)
    private UUID accountId;

    @Column(updatable = false, length = 50)
    private String reference;

    @Column(updatable = false, length = 500)
    private String notes;

    /** {@code null} si no se retuvo nada ({@link #getWithholding}). */
    @Embedded
    private Withholding withholding;

    /** Clave del registro; única por empresa (índice en db/payables.sql). */
    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    /** Nombre visible del autor al registrar (como el nombre del proveedor en la compra). */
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
        // PostgreSQL guarda microsegundos: así la respuesta del alta coincide con la de una lectura posterior.
        createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public UUID getPurchaseId() { return purchaseId; }
    public String getNumber() { return number; }
    /** Lo que baja el saldo, con lo retenido. */
    public BigDecimal getAmount() { return amount; }
    /** Vacía si no se retuvo nada; nunca {@code null}. */
    public Withholding getWithholding() { return withholding == null ? new Withholding() : withholding; }
    /** El dinero que recibió el proveedor. */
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

    /** Sin importe, referencia ni notas. */
    @Override
    public String toString() {
        return "SupplierPayment[id=" + id + ", companyId=" + companyId + ", purchaseId=" + purchaseId + "]";
    }
}
