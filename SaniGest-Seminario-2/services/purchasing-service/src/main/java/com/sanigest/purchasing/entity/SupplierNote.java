package com.sanigest.purchasing.entity;

import com.sanigest.purchasing.dtos.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.enums.SupplierNoteKind;
import com.sanigest.purchasing.enums.SupplierPaymentMethod;
import com.sanigest.purchasing.policy.PurchaseCalculator;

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
 * Nota de crédito o débito que un proveedor emitió sobre una compra, un gasto o un activo registrado. Inmutable: el registro
 * no se edita, y lo que cambia de él (saldo y total neto) lo mueve {@link Purchase#applyNote} en la misma transacción.
 * Pertenece a un único {@code companyId}: toda consulta filtra por él.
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

    /** Correlativo por empresa ({@code NPR-000001}), aparte del NCF del proveedor. */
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

    /** Bienes y servicios, sin ITBIS. */
    @Column(name = "goods_amount", nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal goodsAmount;

    @Column(name = "services_amount", nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal servicesAmount;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal itbis;

    /** {@code null}: una nota anterior a separarlos, que los lleva dentro de bienes o servicios. */
    @Embedded
    private AddedTaxes taxes;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal total;

    /** Dinero que movió la nota: lo que devolvió el proveedor o, en una de débito de contado, lo que se le pagó. */
    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal settled;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", updatable = false, length = 20)
    private SupplierPaymentMethod paymentMethod;

    /** Cuenta de dinero de Billing Service: aquí no se comprueba. */
    @Column(name = "payment_account_id", updatable = false)
    private UUID paymentAccountId;

    @Column(name = "payment_reference", updatable = false, length = 50)
    private String paymentReference;

    /** Mercancía devuelta al proveedor; vacía si la nota no devuelve nada. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "supplier_note_lines", joinColumns = @JoinColumn(name = "note_id"))
    @OrderColumn(name = "line_index")
    private List<PurchaseReceptionLine> returned = new ArrayList<>();

    /** Clave del registro; única por empresa (índice en db/supplier-notes.sql). */
    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    /** Nombre visible del autor al registrar. */
    @Column(name = "created_by_name", nullable = false, updatable = false, length = 200)
    private String createdByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected SupplierNote() {}

    /** @param settled lo que devolvió {@link Purchase#applyNote} */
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
        note.goodsAmount = PurchaseCalculator.round2(command.goodsAmount());
        note.servicesAmount = PurchaseCalculator.round2(command.servicesAmount());
        note.itbis = PurchaseCalculator.round2(command.itbis());
        note.taxes = command.taxes();
        note.total = PurchaseCalculator.round2(command.total());
        note.settled = PurchaseCalculator.round2(settled);
        if (settled.signum() > 0) {
            note.paymentMethod = command.settlement().method();
            note.paymentAccountId = command.settlement().accountId();
            note.paymentReference = command.settlement().reference();
        }
        note.returned.addAll(returned);
        note.idempotencyKey = command.idempotencyKey();
        note.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        note.createdByName = Objects.requireNonNull(createdByName, "createdByName");
        return note;
    }

    @PrePersist
    void onCreate() {
        // PostgreSQL guarda microsegundos: así la respuesta del alta coincide con la de una lectura posterior.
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
    public UUID getIdempotencyKey() { return idempotencyKey; }
    public UUID getCreatedBy() { return createdBy; }
    public String getCreatedByName() { return createdByName; }
    public Instant getCreatedAt() { return createdAt; }

    /** Sin NCF, motivo ni importes. */
    @Override
    public String toString() {
        return "SupplierNote[id=" + id + ", companyId=" + companyId + ", purchaseId=" + purchaseId + ", kind=" + kind + "]";
    }
}
