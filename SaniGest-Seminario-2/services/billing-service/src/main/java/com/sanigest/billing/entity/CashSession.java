package com.sanigest.billing.entity;

import com.sanigest.billing.enums.status.CashSessionStatus;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;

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
 * A user's cash register shift ({@code CAJ-000001}). It keeps the accumulated totals of its collections, which
 * {@link #registerCollection} moves in the collection's transaction with the shift locked, and those of the cash
 * sales and cash refunds the cashier records. It is closed only once with the count:
 * from then on it is immutable. It belongs to a single {@code companyId}: every query filters by it.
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

    /** Internal UUID (User Service) of the cashier. */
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

    /** From here on it accepts no collections, only the count. {@code null} in shifts from before the duration was requested. */
    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "open_idempotency_key", nullable = false, updatable = false)
    private UUID openIdempotencyKey;

    /** Sum of what was applied to invoices. */
    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal collected;

    /** Cash received, before the change. */
    @Column(name = "cash_received", nullable = false, precision = 18, scale = 2)
    private BigDecimal cashReceived;

    @Column(name = "cash_change", nullable = false, precision = 18, scale = 2)
    private BigDecimal cashChange;

    @Column(name = "other_methods", nullable = false, precision = 18, scale = 2)
    private BigDecimal otherMethods;

    @Column(name = "collections_count", nullable = false)
    private int collectionsCount;

    /** Cash from the cash invoices the cashier issued during the shift; {@code null} if there is none. */
    @Column(name = "cash_sales", precision = 18, scale = 2)
    private BigDecimal cashSales;

    /** Cash refunded with credit notes; {@code null} if there is none. */
    @Column(name = "cash_refunds", precision = 18, scale = 2)
    private BigDecimal cashRefunds;

    @Column(name = "counted_cash", precision = 18, scale = 2)
    private BigDecimal countedCash;

    /** {@code countedCash − expectedCash()} at closing; negative if cash is missing. */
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
        session.openingFloat = InvoiceCalculator.roundToCents(Objects.requireNonNull(openingFloat, "openingFloat"));
        session.openIdempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        session.status = CashSessionStatus.OPEN;
        // PostgreSQL stores microseconds: that way the creation's response matches that of a later read.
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

    /** Expired and without a count. It is not a stored status: it depends only on the time. */
    public boolean isExpired(Instant now) {
        return isOpen() && expiresAt != null && !now.isBefore(expiresAt);
    }

    public void extend(Duration duration) {
        if (!isOpen() || expiresAt == null) throw new IllegalStateException("The shift cannot be extended");
        expiresAt = expiresAt.plus(duration);
    }

    /** Adds an already validated collection. Hibernate raises the version: an earlier read becomes outdated. */
    public void registerCollection(BigDecimal applied, BigDecimal cash, BigDecimal change, BigDecimal others) {
        if (!isOpen()) throw new IllegalStateException("The shift is closed");
        collected = collected.add(applied);
        cashReceived = cashReceived.add(cash);
        cashChange = cashChange.add(change);
        otherMethods = otherMethods.add(others);
        collectionsCount++;
    }

    /** Cash sale paid in cash. Also in an expired shift: that money is in the register that is going to be counted. */
    public void registerCashSale(BigDecimal amount) {
        if (!isOpen()) throw new IllegalStateException("The shift is closed");
        cashSales = getCashSales().add(amount);
    }

    /** Cash refund. Like the sales, also in an expired shift. */
    public void registerCashRefund(BigDecimal amount) {
        if (!isOpen()) throw new IllegalStateException("The shift is closed");
        cashRefunds = getCashRefunds().add(amount);
    }

    /** Cash from the collections, without the cash sales. */
    public BigDecimal netCash() {
        return cashReceived.subtract(cashChange);
    }

    /** Opening float + cash from the collections + cash sales − cash refunds. */
    public BigDecimal expectedCash() {
        return openingFloat.add(netCash()).add(getCashSales()).subtract(getCashRefunds());
    }

    /** Count: sets counted, difference and the author of the closing. */
    public void close(BigDecimal counted, String closingNotes, UUID actorId, String actorName, UUID idempotencyKey) {
        if (!isOpen()) throw new IllegalStateException("The shift is already closed");
        countedCash = InvoiceCalculator.roundToCents(counted);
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

    /** No amounts or notes. */
    @Override
    public String toString() {
        return "CashSession[id=" + id + ", companyId=" + companyId + ", status=" + status + "]";
    }
}
