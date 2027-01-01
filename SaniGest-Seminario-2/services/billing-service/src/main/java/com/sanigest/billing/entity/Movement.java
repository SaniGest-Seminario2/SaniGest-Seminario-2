package com.sanigest.billing.entity;

import com.sanigest.billing.enums.category.MoneyAccountName;
import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.category.MovementConcept;
import com.sanigest.billing.enums.category.MovementOrigin;
import com.sanigest.billing.enums.type.MovementTaxType;
import com.sanigest.billing.enums.type.MovementType;
import com.sanigest.billing.enums.type.PaymentMethod;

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
 * Actual money in or out, read-only. It has no table: it joins the invoice collections ({@code invoice_payments}), the invoices
 * issued for cash ({@code invoices}), the credit note refunds ({@code credit_notes}), the supplier payments, the cash
 * purchases and the supplier notes' money received over Kafka ({@code supplier_payment_movements}) and the manual movements
 * ({@code manual_movements}), so nothing is stored twice. A register collection
 * ({@code RCJ-}) is already in its {@code REC-} ones and is not included.
 * <p>
 * What nobody wrote has no concept: {@code conceptCode} and {@code sourceNumber}, the number of its document, say it.
 * <p>
 * Only the money that came in counts from a collection, without what the customer withheld.
 * <p>
 * {@code searchText} replicates {@code SearchText.key} in SQL for Spanish accented letters.
 */
@Entity
@Immutable
@Synchronize({"invoice_payments", "invoices", "credit_notes", "supplier_payment_movements", "manual_movements", "money_accounts",
    "movement_supports"})
@Subselect("""
    SELECT m.*, t.tax_type, a.name AS account_name, CASE WHEN a.name IS NULL THEN a.code END AS account_name_code,
           d.name AS destination_account_name, CASE WHEN d.name IS NULL THEN d.code END AS destination_account_name_code,
           f.file_name AS support_name, f.content_type AS support_type, f.size AS support_size,
           f.uploaded_by_name AS support_uploaded_by_name, f.uploaded_at AS support_uploaded_at,
           lower(translate(concat_ws(chr(10), m.number, m.concept, m.reference, m.source_number),
                                'ÁÉÍÓÚÜÑáéíóúüñ', 'AEIOUUNaeiouun')) AS search_text
    FROM (
        SELECT p.id, p.company_id, p.number, p.payment_date AS movement_date, CAST(NULL AS varchar) AS concept,
               'COLLECTION' AS concept_code, i.number AS source_number, 'CUSTOMER_PAYMENT' AS category, 'INCOME' AS type, 'COLLECTION' AS origin, p.method,
               p.amount - COALESCE(p.isr_withheld, 0) - COALESCE(p.itbis_withheld, 0) AS amount,
               p.account_id, CAST(NULL AS uuid) AS destination_account_id,
               i.customer_name AS party, p.reference, p.notes, p.invoice_id AS source_id, p.created_by_name,
               p.created_at, CAST(NULL AS timestamptz) AS voided_at, CAST(NULL AS varchar) AS voided_by_name,
               CAST(NULL AS varchar) AS void_reason
        FROM invoice_payments p JOIN invoices i ON i.id = p.invoice_id
        WHERE p.amount > COALESCE(p.isr_withheld, 0) + COALESCE(p.itbis_withheld, 0)
        UNION ALL
        SELECT v.id, v.company_id, v.number, v.issue_date, NULL, 'CASH_SALE', v.number, 'CASH_SALE', 'INCOME',
               'CASH_SALE', v.payment_method, v.total, v.payment_account_id, NULL, v.customer_name,
               v.payment_reference, v.notes, v.id, NULL, v.created_at, NULL, NULL, NULL
        FROM invoices v WHERE v.status = 'ISSUED' AND v.payment_condition = 'CASH' AND v.total > 0
        UNION ALL
        SELECT n.id, n.company_id, n.number, n.issue_date, NULL, 'REFUND', n.invoice_number,
               'CUSTOMER_REFUND', 'EXPENSE', 'CREDIT_NOTE_REFUND', n.refund_method, n.refunded,
               n.refund_account_id, NULL, n.customer_name, n.refund_reference, n.reason, n.invoice_id, n.created_by_name,
               n.created_at, NULL, NULL, NULL
        FROM credit_notes n WHERE n.refunded > 0
        UNION ALL
        SELECT s.payment_id, s.company_id, s.number, s.payment_date, s.concept,
               CASE WHEN s.concept IS NOT NULL THEN NULL WHEN s.note_kind = 'CREDIT' THEN 'REFUND'
                    WHEN s.note_kind = 'DEBIT' THEN 'DEBIT_NOTE' ELSE 'PAYMENT' END, s.source_number, s.category,
               CASE WHEN s.note_kind = 'CREDIT' THEN 'INCOME' ELSE 'EXPENSE' END,
               CASE WHEN s.note_kind IS NOT NULL THEN 'SUPPLIER_NOTE' WHEN s.payment_id = s.purchase_id THEN 'CASH_PURCHASE' ELSE 'SUPPLIER_PAYMENT' END, s.method,
               s.amount, s.account_id, NULL, s.supplier_name, s.reference, s.notes, s.purchase_id, s.created_by_name,
               s.created_at, NULL, NULL, NULL
        FROM supplier_payment_movements s
        UNION ALL
        SELECT o.id, o.company_id, o.number, o.movement_date, o.concept, NULL, NULL, o.category, o.type, 'MANUAL', o.method,
               o.amount, o.account_id, o.destination_account_id, o.party, o.reference, o.notes, NULL, o.created_by_name,
               o.created_at, o.voided_at, o.voided_by_name, o.void_reason
        FROM manual_movements o
    ) m
    LEFT JOIN manual_movements t ON t.id = m.id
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

    @Enumerated(EnumType.STRING)
    @Column(name = "concept_code")
    private MovementConcept conceptCode;

    @Column(name = "source_number")
    private String sourceNumber;

    @Enumerated(EnumType.STRING)
    private MovementCategory category;

    /** Only in a manual tax payment that recorded it. */
    @Enumerated(EnumType.STRING)
    @Column(name = "tax_type")
    private MovementTaxType taxType;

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

    /** If the company has not named the account, whose name is then {@code null}. */
    @Enumerated(EnumType.STRING)
    @Column(name = "account_name_code")
    private MoneyAccountName accountNameCode;

    @Column(name = "destination_account_id")
    private UUID destinationAccountId;

    @Column(name = "destination_account_name")
    private String destinationAccountName;

    @Enumerated(EnumType.STRING)
    @Column(name = "destination_account_name_code")
    private MoneyAccountName destinationAccountNameCode;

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
    /** {@code null} in an internal transfer. */
    /** {@code null} if a person wrote the concept. */
    public MovementConcept getConceptCode() { return conceptCode; }
    /** Number of the invoice or purchase; {@code null} in a manual movement and in some old payments with a written concept. */
    public String getSourceNumber() { return sourceNumber; }
    public MovementCategory getCategory() { return category; }
    public MovementTaxType getTaxType() { return taxType; }
    public MovementType getType() { return type; }
    public MovementOrigin getOrigin() { return origin; }
    /** {@code null} in an internal transfer and in cash sales and purchases that did not record it. */
    public PaymentMethod getMethod() { return method; }
    public BigDecimal getAmount() { return amount; }
    /** {@code null} in movements recorded before the account was requested. */
    public UUID getAccountId() { return accountId; }
    /** The account's current name, not the one it had when recording. */
    public String getAccountName() { return accountName; }
    public MoneyAccountName getAccountNameCode() { return accountNameCode; }
    public UUID getDestinationAccountId() { return destinationAccountId; }
    public String getDestinationAccountName() { return destinationAccountName; }
    public MoneyAccountName getDestinationAccountNameCode() { return destinationAccountNameCode; }
    public String getParty() { return party; }
    public String getReference() { return reference; }
    public String getNotes() { return notes; }
    /** Source invoice or purchase; {@code null} if it is manual. */
    public UUID getSourceId() { return sourceId; }
    /** {@code null} in cash sales and purchases: they do not store their author's name. */
    public String getCreatedByName() { return createdByName; }
    public Instant getCreatedAt() { return createdAt; }
    /** Whether the money came into that account or went out of it. */
    public boolean touches(UUID account) {
        return account.equals(accountId) || account.equals(destinationAccountId);
    }

    /** Signed, from the point of view of one of its accounts: a transfer subtracts at the source and adds at the destination. */
    public BigDecimal amountIn(UUID account) {
        return type == MovementType.INCOME || account.equals(destinationAccountId) ? amount : amount.negate();
    }

    /** Only a manual one. */
    public boolean isVoided() { return voidedAt != null; }
    public Instant getVoidedAt() { return voidedAt; }
    public String getVoidedByName() { return voidedByName; }
    public String getVoidReason() { return voidReason; }
    /** {@code null} without a supporting document, like the file's other data. */
    public String getSupportName() { return supportName; }
    public String getSupportType() { return supportType; }
    public Integer getSupportSize() { return supportSize; }
    public String getSupportUploadedByName() { return supportUploadedByName; }
    public Instant getSupportUploadedAt() { return supportUploadedAt; }

    /** No amount, concept, third parties or notes. */
    @Override
    public String toString() {
        return "Movement[id=" + id + ", companyId=" + companyId + ", origin=" + origin + "]";
    }
}
