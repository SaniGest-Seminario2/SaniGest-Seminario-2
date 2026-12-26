package com.sanigest.billing.entity;

import com.sanigest.billing.enums.MovementOrigin;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.enums.PaymentMethod;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.Subselect;
import org.hibernate.annotations.Synchronize;

/**
 * Entrada o salida efectiva de dinero, de solo lectura. No tiene tabla: une los cobros de factura
 * ({@code invoice_payments}), las facturas emitidas de contado ({@code invoices}), las devoluciones de
 * notas de crédito ({@code credit_notes}), los pagos a proveedores, las compras de
 * contado y el dinero de las notas de proveedores recibidos por Kafka ({@code supplier_payment_movements}) y los movimientos manuales
 * ({@code manual_movements}), así que nada se guarda dos veces. Un cobro en caja
 * ({@code RCJ-}) ya está en sus {@code REC-} y no se incluye.
 * <p>
 * De un cobro solo cuenta el dinero que entró, sin lo que retuvo el cliente.
 * <p>
 * {@code searchText} replica {@code SearchText.key} en SQL para las letras acentuadas del español.
 */
@Entity
@Immutable
@Synchronize({"invoice_payments", "invoices", "credit_notes", "supplier_payment_movements", "manual_movements", "money_accounts",
    "movement_supports"})
@Subselect("""
    SELECT m.*, a.name AS account_name, d.name AS destination_account_name,
           f.file_name AS support_name, f.content_type AS support_type, f.size AS support_size,
           f.uploaded_by_name AS support_uploaded_by_name, f.uploaded_at AS support_uploaded_at,
           lower(translate(concat_ws(chr(10), m.number, m.concept, m.reference),
                                'ÁÉÍÓÚÜÑáéíóúüñ', 'AEIOUUNaeiouun')) AS search_text
    FROM (
        SELECT p.id, p.company_id, p.number, p.payment_date AS movement_date, 'Cobro de ' || i.number AS concept,
               'Cobros de clientes' AS category, 'INCOME' AS type, 'COLLECTION' AS origin, p.method,
               p.amount - COALESCE(p.isr_withheld, 0) - COALESCE(p.itbis_withheld, 0) AS amount,
               p.account_id, CAST(NULL AS uuid) AS destination_account_id,
               i.customer_name AS party, p.reference, p.notes, p.invoice_id AS source_id, p.created_by_name,
               p.created_at, CAST(NULL AS timestamptz) AS voided_at, CAST(NULL AS varchar) AS voided_by_name,
               CAST(NULL AS varchar) AS void_reason
        FROM invoice_payments p JOIN invoices i ON i.id = p.invoice_id
        WHERE p.amount > COALESCE(p.isr_withheld, 0) + COALESCE(p.itbis_withheld, 0)
        UNION ALL
        SELECT v.id, v.company_id, v.number, v.issue_date, 'Venta de contado', 'Ventas de contado', 'INCOME',
               'CASH_SALE', v.payment_method, v.total, v.payment_account_id, NULL, v.customer_name,
               v.payment_reference, v.notes, v.id, NULL, v.created_at, NULL, NULL, NULL
        FROM invoices v WHERE v.status = 'ISSUED' AND v.payment_condition = 'CASH' AND v.total > 0
        UNION ALL
        SELECT n.id, n.company_id, n.number, n.issue_date, 'Devolución de ' || n.invoice_number,
               'Devoluciones a clientes', 'EXPENSE', 'CREDIT_NOTE_REFUND', n.refund_method, n.refunded,
               n.refund_account_id, NULL, n.customer_name, n.refund_reference, n.reason, n.invoice_id, n.created_by_name,
               n.created_at, NULL, NULL, NULL
        FROM credit_notes n WHERE n.refunded > 0
        UNION ALL
        SELECT s.payment_id, s.company_id, s.number, s.payment_date, s.concept, s.category,
               CASE WHEN s.note_kind = 'CREDIT' THEN 'INCOME' ELSE 'EXPENSE' END,
               CASE WHEN s.note_kind IS NOT NULL THEN 'SUPPLIER_NOTE' WHEN s.payment_id = s.purchase_id THEN 'CASH_PURCHASE' ELSE 'SUPPLIER_PAYMENT' END, s.method,
               s.amount, s.account_id, NULL, s.supplier_name, s.reference, s.notes, s.purchase_id, s.created_by_name,
               s.created_at, NULL, NULL, NULL
        FROM supplier_payment_movements s
        UNION ALL
        SELECT o.id, o.company_id, o.number, o.movement_date, o.concept, o.category, o.type, 'MANUAL', o.method,
               o.amount, o.account_id, o.destination_account_id, o.party, o.reference, o.notes, NULL, o.created_by_name,
               o.created_at, o.voided_at, o.voided_by_name, o.void_reason
        FROM manual_movements o
    ) m
    LEFT JOIN money_accounts a ON a.id = m.account_id
    LEFT JOIN money_accounts d ON d.id = m.destination_account_id
    LEFT JOIN movement_supports f ON f.movement_id = m.id""")
public class Movement {

    @Id
    private UUID id;

    @Column(name = "company_id")
    private long companyId;

    private String number;

    @Column(name = "movement_date")
    private LocalDate date;

    private String concept;

    private String category;

    @Enumerated(EnumType.STRING)
    private MovementType type;

    @Enumerated(EnumType.STRING)
    private MovementOrigin origin;

    @Enumerated(EnumType.STRING)
    private PaymentMethod method;

    private BigDecimal amount;

    @Column(name = "account_id")
    private UUID accountId;

    @Column(name = "account_name")
    private String accountName;

    @Column(name = "destination_account_id")
    private UUID destinationAccountId;

    @Column(name = "destination_account_name")
    private String destinationAccountName;

    private String party;

    private String reference;

    private String notes;

    @Column(name = "source_id")
    private UUID sourceId;

    @Column(name = "created_by_name")
    private String createdByName;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "voided_at")
    private Instant voidedAt;

    @Column(name = "voided_by_name")
    private String voidedByName;

    @Column(name = "void_reason")
    private String voidReason;

    @Column(name = "support_name")
    private String supportName;

    @Column(name = "support_type")
    private String supportType;

    @Column(name = "support_size")
    private Integer supportSize;

    @Column(name = "support_uploaded_by_name")
    private String supportUploadedByName;

    @Column(name = "support_uploaded_at")
    private Instant supportUploadedAt;

    @Column(name = "search_text")
    private String searchText;

    protected Movement() {}

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public String getNumber() { return number; }
    public LocalDate getDate() { return date; }
    public String getConcept() { return concept; }
    /** {@code null} en una transferencia interna. */
    public String getCategory() { return category; }
    public MovementType getType() { return type; }
    public MovementOrigin getOrigin() { return origin; }
    /** {@code null} en una transferencia interna y en las ventas y compras de contado que no lo registraron. */
    public PaymentMethod getMethod() { return method; }
    public BigDecimal getAmount() { return amount; }
    /** {@code null} en los movimientos registrados antes de pedir la cuenta. */
    public UUID getAccountId() { return accountId; }
    /** Nombre actual de la cuenta, no el que tenía al registrar. */
    public String getAccountName() { return accountName; }
    public UUID getDestinationAccountId() { return destinationAccountId; }
    public String getDestinationAccountName() { return destinationAccountName; }
    public String getParty() { return party; }
    public String getReference() { return reference; }
    public String getNotes() { return notes; }
    /** Factura o compra de origen; {@code null} si es manual. */
    public UUID getSourceId() { return sourceId; }
    /** {@code null} en las ventas y compras de contado: no guardan el nombre de su autor. */
    public String getCreatedByName() { return createdByName; }
    public Instant getCreatedAt() { return createdAt; }
    /** Si el dinero entró en esa cuenta o salió de ella. */
    public boolean touches(UUID account) {
        return account.equals(accountId) || account.equals(destinationAccountId);
    }

    /** Con signo, visto desde una de sus cuentas: una transferencia resta en el origen y suma en el destino. */
    public BigDecimal amountIn(UUID account) {
        return type == MovementType.INCOME || account.equals(destinationAccountId) ? amount : amount.negate();
    }

    /** Solo uno manual. */
    public boolean isVoided() { return voidedAt != null; }
    public Instant getVoidedAt() { return voidedAt; }
    public String getVoidedByName() { return voidedByName; }
    public String getVoidReason() { return voidReason; }
    /** {@code null} sin soporte, igual que los demás datos del archivo. */
    public String getSupportName() { return supportName; }
    public String getSupportType() { return supportType; }
    public Integer getSupportSize() { return supportSize; }
    public String getSupportUploadedByName() { return supportUploadedByName; }
    public Instant getSupportUploadedAt() { return supportUploadedAt; }

    /** Sin importe, concepto, terceros ni notas. */
    @Override
    public String toString() {
        return "Movement[id=" + id + ", companyId=" + companyId + ", origin=" + origin + "]";
    }
}
