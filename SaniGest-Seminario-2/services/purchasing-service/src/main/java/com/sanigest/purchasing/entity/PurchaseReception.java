package com.sanigest.purchasing.entity;

import com.sanigest.purchasing.entity.embeddable.PurchaseReceptionLine;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Goods received from a registered purchase: all of it or a part. Immutable, like {@link SupplierPayment}. It belongs
 * to a single {@code companyId}: every query filters by it. The purchase's status is moved by
 * {@link Purchase#applyReception} in the same transaction.
 */
@Entity
@Table(name = "purchase_receptions")
public class PurchaseReception {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Column(name = "purchase_id", nullable = false, updatable = false)
    private UUID purchaseId;

    /** Sequence per company ({@code RCP-000001}). */
    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    @Column(name = "reception_date", nullable = false, updatable = false)
    private LocalDate receptionDate;

    @Column(updatable = false, length = 500)
    private String notes;

    /** Catalog Service warehouse; {@code null} as {@code V2__purchase_warehouse.sql} says. */
    @Column(name = "warehouse_id", updatable = false)
    private UUID warehouseId;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "purchase_reception_lines", joinColumns = @JoinColumn(name = "reception_id"))
    @OrderColumn(name = "line_index")
    private List<PurchaseReceptionLine> lines = new ArrayList<>();

    /** Record key; unique per company ({@code uk_purchase_receptions_company_idempotency_key}). */
    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    /** Author's display name when recording. */
    @Column(name = "created_by_name", nullable = false, updatable = false, length = 200)
    private String createdByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PurchaseReception() {}

    public static PurchaseReception create(Purchase purchase, String number, LocalDate receptionDate, String notes,
            UUID warehouseId, List<PurchaseReceptionLine> lines, UUID idempotencyKey, UUID createdBy, String createdByName) {
        var reception = new PurchaseReception();
        reception.id = UUID.randomUUID();
        reception.companyId = purchase.getCompanyId();
        reception.purchaseId = purchase.getId();
        reception.number = Objects.requireNonNull(number, "number");
        reception.receptionDate = Objects.requireNonNull(receptionDate, "receptionDate");
        reception.notes = notes;
        reception.warehouseId = warehouseId;
        reception.lines.addAll(lines);
        reception.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        reception.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        reception.createdByName = Objects.requireNonNull(createdByName, "createdByName");
        return reception;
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
    public LocalDate getReceptionDate() { return receptionDate; }
    public String getNotes() { return notes; }
    public UUID getWarehouseId() { return warehouseId; }
    public List<PurchaseReceptionLine> getLines() { return Collections.unmodifiableList(lines); }
    public UUID getIdempotencyKey() { return idempotencyKey; }
    public UUID getCreatedBy() { return createdBy; }
    public String getCreatedByName() { return createdByName; }
    public Instant getCreatedAt() { return createdAt; }

    /** Without notes. */
    @Override
    public String toString() {
        return "PurchaseReception[id=" + id + ", companyId=" + companyId + ", purchaseId=" + purchaseId + "]";
    }
}
