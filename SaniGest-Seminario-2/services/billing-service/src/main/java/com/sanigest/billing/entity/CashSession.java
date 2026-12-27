package com.sanigest.billing.entity;

import com.sanigest.billing.enums.CashSessionStatus;
import com.sanigest.billing.policy.InvoiceCalculator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Turno de caja de un usuario ({@code CAJ-000001}). Lleva los totales acumulados de sus cobros, que mueve
 * {@link #registerCollection} en la transacción del cobro con el turno bloqueado, y los de las ventas de contado y
 * devoluciones en efectivo que registra el cajero. Se cierra una sola vez con el arqueo:
 * desde entonces es inmutable. Pertenece a un único {@code companyId}: toda consulta filtra por él.
 */
@Entity
@Table(name = "cash_sessions")
public class CashSession {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    /** UUID interno (User Service) del cajero. */
    @Column(name = "cashier_id", nullable = false, updatable = false)
    private UUID cashierId;

    @Column(name = "cashier_name", nullable = false, updatable = false, length = 200)
    private String cashierName;

    @Column(name = "opening_float", nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal openingFloat;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private CashSessionStatus status;

    @Column(name = "opened_at", nullable = false, updatable = false)
    private Instant openedAt;

    /** Desde aquí no admite cobros, solo el arqueo. {@code null} en los turnos anteriores a pedir la duración. */
    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "open_idempotency_key", nullable = false, updatable = false)
    private UUID openIdempotencyKey;

    /** Suma de lo aplicado a facturas. */
    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal collected;

    /** Efectivo recibido, antes del cambio. */
    @Column(name = "cash_received", nullable = false, precision = 18, scale = 2)
    private BigDecimal cashReceived;

    @Column(name = "cash_change", nullable = false, precision = 18, scale = 2)
    private BigDecimal cashChange;

    @Column(name = "other_methods", nullable = false, precision = 18, scale = 2)
    private BigDecimal otherMethods;

    @Column(name = "collections_count", nullable = false)
    private int collectionsCount;

    /** Efectivo de las facturas de contado que emitió el cajero durante el turno; {@code null} si no hay. */
    @Column(name = "cash_sales", precision = 18, scale = 2)
    private BigDecimal cashSales;

    /** Efectivo que devolvió con notas de crédito; {@code null} si no hay. */
    @Column(name = "cash_refunds", precision = 18, scale = 2)
    private BigDecimal cashRefunds;

    @Column(name = "counted_cash", precision = 18, scale = 2)
    private BigDecimal countedCash;

    /** {@code countedCash − expectedCash()} al cerrar; negativa si falta efectivo. */
    @Column(precision = 18, scale = 2)
    private BigDecimal difference;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "closed_by")
    private UUID closedBy;

    @Column(name = "closed_by_name", length = 200)
    private String closedByName;

    @Column(length = 500)
    private String notes;

    @Column(name = "close_idempotency_key")
    private UUID closeIdempotencyKey;

    @Version
    private long version;

    protected CashSession() {}

    public static CashSession open(long companyId, String number, UUID cashierId, String cashierName,
            BigDecimal openingFloat, Duration duration, UUID idempotencyKey, Instant now) {
        var session = new CashSession();
        session.id = UUID.randomUUID();
        session.companyId = companyId;
        session.number = Objects.requireNonNull(number, "number");
        session.cashierId = Objects.requireNonNull(cashierId, "cashierId");
        session.cashierName = Objects.requireNonNull(cashierName, "cashierName");
        session.openingFloat = InvoiceCalculator.round2(Objects.requireNonNull(openingFloat, "openingFloat"));
        session.openIdempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        session.status = CashSessionStatus.OPEN;
        // PostgreSQL guarda microsegundos: así la respuesta del alta coincide con la de una lectura posterior.
        session.openedAt = now.truncatedTo(ChronoUnit.MICROS);
        session.expiresAt = session.openedAt.plus(duration);
        session.collected = InvoiceCalculator.ZERO;
        session.cashReceived = InvoiceCalculator.ZERO;
        session.cashChange = InvoiceCalculator.ZERO;
        session.otherMethods = InvoiceCalculator.ZERO;
        return session;
    }

    public boolean isOpen() {
        return status == CashSessionStatus.OPEN;
    }

    /** Vencido y sin arqueo. No es un estado guardado: depende solo de la hora. */
    public boolean isExpired(Instant now) {
        return isOpen() && expiresAt != null && !now.isBefore(expiresAt);
    }

    public void extend(Duration duration) {
        if (!isOpen() || expiresAt == null) throw new IllegalStateException("El turno no se puede extender");
        expiresAt = expiresAt.plus(duration);
    }

    /** Suma un cobro ya validado. Hibernate sube la versión: una lectura previa queda desactualizada. */
    public void registerCollection(BigDecimal applied, BigDecimal cash, BigDecimal change, BigDecimal others) {
        if (!isOpen()) throw new IllegalStateException("El turno está cerrado");
        collected = collected.add(applied);
        cashReceived = cashReceived.add(cash);
        cashChange = cashChange.add(change);
        otherMethods = otherMethods.add(others);
        collectionsCount++;
    }

    /** Venta de contado en efectivo. También en un turno vencido: ese dinero está en la caja que se va a contar. */
    public void registerCashSale(BigDecimal amount) {
        if (!isOpen()) throw new IllegalStateException("El turno está cerrado");
        cashSales = getCashSales().add(amount);
    }

    /** Devolución en efectivo. Como las ventas, también en un turno vencido. */
    public void registerCashRefund(BigDecimal amount) {
        if (!isOpen()) throw new IllegalStateException("El turno está cerrado");
        cashRefunds = getCashRefunds().add(amount);
    }

    /** Efectivo de los cobros, sin las ventas de contado. */
    public BigDecimal netCash() {
        return cashReceived.subtract(cashChange);
    }

    /** Fondo inicial + efectivo de los cobros + ventas en efectivo − devoluciones en efectivo. */
    public BigDecimal expectedCash() {
        return openingFloat.add(netCash()).add(getCashSales()).subtract(getCashRefunds());
    }

    /** Arqueo: fija contado, diferencia y autor del cierre. */
    public void close(BigDecimal counted, String closingNotes, UUID actorId, String actorName, UUID idempotencyKey) {
        if (!isOpen()) throw new IllegalStateException("El turno ya está cerrado");
        countedCash = InvoiceCalculator.round2(counted);
        difference = countedCash.subtract(expectedCash());
        notes = closingNotes;
        closedBy = Objects.requireNonNull(actorId, "actorId");
        closedByName = Objects.requireNonNull(actorName, "actorName");
        closeIdempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        closedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        status = CashSessionStatus.CLOSED;
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public String getNumber() { return number; }
    public UUID getCashierId() { return cashierId; }
    public String getCashierName() { return cashierName; }
    public BigDecimal getOpeningFloat() { return openingFloat; }
    public CashSessionStatus getStatus() { return status; }
    public Instant getOpenedAt() { return openedAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public UUID getOpenIdempotencyKey() { return openIdempotencyKey; }
    public BigDecimal getCollected() { return collected; }
    public BigDecimal getCashReceived() { return cashReceived; }
    public BigDecimal getCashChange() { return cashChange; }
    public BigDecimal getOtherMethods() { return otherMethods; }
    public int getCollectionsCount() { return collectionsCount; }
    public BigDecimal getCashSales() { return cashSales == null ? InvoiceCalculator.ZERO : cashSales; }
    public BigDecimal getCashRefunds() { return cashRefunds == null ? InvoiceCalculator.ZERO : cashRefunds; }
    public BigDecimal getCountedCash() { return countedCash; }
    public BigDecimal getDifference() { return difference; }
    public Instant getClosedAt() { return closedAt; }
    public UUID getClosedBy() { return closedBy; }
    public String getClosedByName() { return closedByName; }
    public String getNotes() { return notes; }
    public UUID getCloseIdempotencyKey() { return closeIdempotencyKey; }
    public long getVersion() { return version; }

    /** Sin importes ni notas. */
    @Override
    public String toString() {
        return "CashSession[id=" + id + ", companyId=" + companyId + ", status=" + status + "]";
    }
}
