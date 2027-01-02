package com.sanigest.purchasing.entity;

import com.sanigest.purchasing.dtos.command.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.entity.embeddable.AddedTaxes;
import com.sanigest.purchasing.entity.embeddable.PurchaseReceptionLine;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embedded;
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
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Credit or debit note a supplier issued on a registered purchase, expense or asset. Immutable: the document is not edited,
 * and what changes in it (balance and net total) is moved by {@link Purchase#applyNote} in the same transaction.
 * It belongs to a single {@code companyId}: every query filters by it.
 */
@Entity
@Table(name = "supplier_notes")
public class SupplierNote {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Column(name = "purchase_id", nullable = false, updatable = false)
    private UUID purchaseId;

    @Column(name = "supplier_id", nullable = false, updatable = false)
    private UUID supplierId;

    /** Sequence per company ({@code NPR-000001}), apart from the supplier's NCF. */
    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 10)
    private SupplierNoteKind kind;

    @Column(nullable = false, updatable = false, length = 13)
    private String ncf;

    @Column(name = "note_date", nullable = false, updatable = false)
    private LocalDate noteDate;

    @Column(nullable = false, updatable = false, length = 500)
    private String reason;

    /** Goods and services, without ITBIS. */
    @Column(name = "goods_amount", nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal goodsAmount;

    @Column(name = "services_amount", nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal servicesAmount;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal itbis;

    /** {@code null}: a note from before they were separated, which carries them inside goods or services. */
    @Embedded
    private AddedTaxes taxes;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal total;

    /** Money the note moved: what the supplier returned or, in a debit one of a cash document, what was paid to them. */
    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal settled;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", updatable = false, length = 20)
    private SupplierPaymentMethod paymentMethod;

    /** Billing Service money account: it is not checked here. */
    @Column(name = "payment_account_id", updatable = false)
    private UUID paymentAccountId;

    @Column(name = "payment_reference", updatable = false, length = 50)
    private String paymentReference;

    /** Catalog Service warehouse; {@code null} as {@code V2__purchase_warehouse.sql} says. */
    @Column(name = "warehouse_id", updatable = false)
    private UUID warehouseId;

    /** Goods returned to the supplier; empty if the note returns nothing. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "supplier_note_lines", joinColumns = @JoinColumn(name = "note_id"))
    @OrderColumn(name = "line_index")
    private List<PurchaseReceptionLine> returned = new ArrayList<>();

    /** Record key; unique per company ({@code uk_supplier_notes_company_idempotency_key}). */
    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    /** Author's display name when recording. */
    @Column(name = "created_by_name", nullable = false, updatable = false, length = 200)
    private String createdByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected SupplierNote() {}

    /** @param settled what {@link Purchase#applyNote} returned */
    public static SupplierNote create(RegisterSupplierNoteCommand command, Purchase purchase, String number,
            BigDecimal settled, List<PurchaseReceptionLine> returned, UUID createdBy, String createdByName) {
        var note = new SupplierNote();
        note.id = UUID.randomUUID();
        note.companyId = purchase.getCompanyId();
        note.purchaseId = purchase.getId();
        note.supplierId = purchase.getSupplierId();
        note.number = Objects.requireNonNull(number, "number");
        note.kind = command.kind();
        note.ncf = command.ncf();
        note.noteDate = command.noteDate();
        note.reason = command.reason();
        note.goodsAmount = PurchaseCalculator.roundToCents(command.goodsAmount());
        note.servicesAmount = PurchaseCalculator.roundToCents(command.servicesAmount());
        note.itbis = PurchaseCalculator.roundToCents(command.itbis());
        note.taxes = command.taxes();
        note.total = PurchaseCalculator.roundToCents(command.total());
        note.settled = PurchaseCalculator.roundToCents(settled);
        if (settled.signum() > 0) {
            note.paymentMethod = command.settlement().method();
            note.paymentAccountId = command.settlement().accountId();
            note.paymentReference = command.settlement().reference();
        }
        note.warehouseId = returned.isEmpty() ? null : command.warehouseId();
        note.returned.addAll(returned);
        note.idempotencyKey = command.idempotencyKey();
        note.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        note.createdByName = Objects.requireNonNull(createdByName, "createdByName");
        return note;
    }

    @PrePersist
    void onCreate() {
        // PostgreSQL stores microseconds: that way the creation's response matches that of a later read.
        createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public UUID getPurchaseId() { return purchaseId; }
    public UUID getSupplierId() { return supplierId; }
    public String getNumber() { return number; }
    public SupplierNoteKind getKind() { return kind; }
    public String getNcf() { return ncf; }
    public LocalDate getNoteDate() { return noteDate; }
    public String getReason() { return reason; }
    public BigDecimal getGoodsAmount() { return goodsAmount; }
    public BigDecimal getServicesAmount() { return servicesAmount; }
    public BigDecimal getItbis() { return itbis; }
    public AddedTaxes getTaxes() { return taxes == null ? AddedTaxes.NONE : taxes; }
    public BigDecimal getTotal() { return total; }
    public BigDecimal getSettled() { return settled; }
    public SupplierPaymentMethod getPaymentMethod() { return paymentMethod; }
    public UUID getPaymentAccountId() { return paymentAccountId; }
    public String getPaymentReference() { return paymentReference; }
    public List<PurchaseReceptionLine> getReturned() { return Collections.unmodifiableList(returned); }
    public UUID getWarehouseId() { return warehouseId; }
    public UUID getIdempotencyKey() { return idempotencyKey; }
    public UUID getCreatedBy() { return createdBy; }
    public String getCreatedByName() { return createdByName; }
    public Instant getCreatedAt() { return createdAt; }

    /** Without NCF, reason or amounts. */
    @Override
    public String toString() {
        return "SupplierNote[id=" + id + ", companyId=" + companyId + ", purchaseId=" + purchaseId + ", kind=" + kind + "]";
    }
}
