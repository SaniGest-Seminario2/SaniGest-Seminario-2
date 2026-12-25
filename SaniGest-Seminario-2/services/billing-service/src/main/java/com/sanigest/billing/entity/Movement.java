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
 * ({@code invoice_payments}), los pagos a proveedores recibidos por Kafka ({@code supplier_payment_movements}) y los
 * movimientos manuales ({@code manual_movements}), así que ningún cobro se guarda dos veces. Un cobro en caja
 * ({@code RCJ-}) ya está en sus {@code REC-} y no se incluye.
 * <p>
 * {@code searchText} replica {@code SearchText.key} en SQL para las letras acentuadas del español.
 */
@Entity
@Immutable
@Synchronize({"invoice_payments", "invoices", "supplier_payment_movements", "manual_movements", "money_accounts"})
@Subselect("""
    SELECT m.*, a.name AS account_name, d.name AS destination_account_name,
           lower(translate(concat_ws(chr(10), m.number, m.concept, m.reference),
                                'ÁÉÍÓÚÜÑáéíóúüñ', 'AEIOUUNaeiouun')) AS search_text
    FROM (
        SELECT p.id, p.company_id, p.number, p.payment_date AS movement_date, 'Cobro de ' || i.number AS concept,
               'Cobros de clientes' AS category, 'INCOME' AS type, 'COLLECTION' AS origin, p.method, p.amount,
               CAST(NULL AS uuid) AS account_id, CAST(NULL AS uuid) AS destination_account_id,
               i.customer_name AS party, p.reference, p.notes, p.invoice_id AS source_id, p.created_by_name,
               p.created_at
        FROM invoice_payments p JOIN invoices i ON i.id = p.invoice_id
        UNION ALL
        SELECT s.payment_id, s.company_id, s.number, s.payment_date, s.concept, s.category, 'EXPENSE',
               'SUPPLIER_PAYMENT', s.method, s.amount, NULL, NULL, s.supplier_name, s.reference, s.notes,
               s.purchase_id, s.created_by_name, s.created_at
        FROM supplier_payment_movements s
        UNION ALL
        SELECT o.id, o.company_id, o.number, o.movement_date, o.concept, o.category, o.type, 'MANUAL', o.method,
               o.amount, o.account_id, o.destination_account_id, o.party, o.reference, o.notes, NULL, o.created_by_name,
               o.created_at
        FROM manual_movements o
    ) m
    LEFT JOIN money_accounts a ON a.id = m.account_id
    LEFT JOIN money_accounts d ON d.id = m.destination_account_id""")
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
    /** {@code null} en una transferencia interna. */
    public PaymentMethod getMethod() { return method; }
    public BigDecimal getAmount() { return amount; }
    /** {@code null} en los cobros y pagos: aún no guardan la cuenta. */
    public UUID getAccountId() { return accountId; }
    /** Nombre actual de la cuenta, no el que tenía al registrar. */
    public String getAccountName() { return accountName; }
    public UUID getDestinationAccountId() { return destinationAccountId; }
    public String getDestinationAccountName() { return destinationAccountName; }
    public String getParty() { return party; }
    public String getReference() { return reference; }
    public String getNotes() { return notes; }
    /** Factura del cobro o compra del pago; {@code null} si es manual. */
    public UUID getSourceId() { return sourceId; }
    public String getCreatedByName() { return createdByName; }
    public Instant getCreatedAt() { return createdAt; }

    /** Sin importe, concepto, terceros ni notas. */
    @Override
    public String toString() {
        return "Movement[id=" + id + ", companyId=" + companyId + ", origin=" + origin + "]";
    }
}
