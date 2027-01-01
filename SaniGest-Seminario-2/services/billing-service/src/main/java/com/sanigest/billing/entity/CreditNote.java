package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.command.CashPayment;
import com.sanigest.billing.dtos.command.CreateCreditNoteCommand;
import com.sanigest.billing.dtos.integration.InvoiceIssuer;
import com.sanigest.billing.entity.embeddable.CreditNoteLine;
import com.sanigest.billing.entity.embeddable.IssuerDetails;
import com.sanigest.billing.entity.embeddable.SaleTaxes;
import com.sanigest.billing.enums.type.IncomeType;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
 * Credit note on an issued invoice: it reduces it in whole or in part. Immutable, except for the e-NCF of one the DGII
 * rejected. It belongs to a single {@code companyId}: every query filters by it. {@link Invoice#applyCredit} moves the
 * invoice's balance in the same transaction.
 */
@Entity
@Table(name = "credit_notes")
public class CreditNote implements FiscalDocument {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    /** Sequential per company ({@code NC-000001}). */
    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    /** {@code B04} + 8 digits; electronic, {@code E34} + 10. */
    @Column(nullable = false, length = 13)
    private String ncf;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    @Column(name = "invoice_number", nullable = false, updatable = false, length = 20)
    private String invoiceNumber;

    /** NCF of the invoice it modifies. */
    @Column(name = "invoice_ncf", nullable = false, updatable = false, length = 13)
    private String invoiceNcf;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Column(name = "customer_name", nullable = false, updatable = false, length = 200)
    private String customerName;

    @Column(name = "customer_tax_id", updatable = false, length = 11)
    private String customerTaxId;

    @Column(name = "issuer_name", nullable = false, updatable = false, length = 255)
    private String issuerName;

    @Column(name = "issuer_tax_id", nullable = false, updatable = false, length = 11)
    private String issuerTaxId;

    /** {@code null} in those from before they were stored. */
    @Embedded
    private IssuerDetails issuerDetails;

    @Column(name = "issue_date", nullable = false, updatable = false)
    private LocalDate issueDate;

    @Column(nullable = false, updatable = false, length = 500)
    private String reason;

    /** Whether the products returned to inventory. */
    @Column(nullable = false, updatable = false)
    private boolean restocked;

    @ElementCollection
    @CollectionTable(name = "credit_note_lines", joinColumns = @JoinColumn(name = "credit_note_id"))
    @OrderColumn(name = "line_index")
    private List<CreditNoteLine> lines = new ArrayList<>();

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal subtotal;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal discount;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal itbis;

    /** Those of the invoice in proportion to what was credited, added into {@code total}. */
    @Embedded
    private SaleTaxes taxes;

    /** That of the invoice; {@code null} in those from before it was requested. */
    @Enumerated(EnumType.STRING)
    @Column(name = "income_type", updatable = false, length = 20)
    private IncomeType incomeType;

    /** Issued more than 30 days after the invoice: it does not return the ITBIS. {@code null} in those from before this rule. */
    @Column(name = "itbis_excluded", updatable = false)
    private Boolean itbisExcluded;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal total;

    /** Part of the total refunded in money; the rest lowered the outstanding balance. */
    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal refunded;

    /** How and from which account the refund went out; {@code null} if there was none. */
    @Enumerated(EnumType.STRING)
    @Column(name = "refund_method", updatable = false, length = 20)
    private PaymentMethod refundMethod;

    @Column(name = "refund_account_id", updatable = false)
    private UUID refundAccountId;

    @Column(name = "refund_reference", updatable = false, length = 50)
    private String refundReference;

    /** Cash register shift the refunded cash came out of; {@code null} if it did not come out of any. */
    @Column(name = "cash_session_id", updatable = false)
    private UUID cashSessionId;

    /** Record key; unique per company ({@code uk_credit_notes_company_idempotency_key}). */
    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    /** Author's display name when recording. */
    @Column(name = "created_by_name", nullable = false, updatable = false, length = 200)
    private String createdByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CreditNote() {}

    /**
     * From a command already validated against the invoice. It still has to be applied ({@link #refund})
     * and numbered ({@link #number}).
     *
     * @param before amount without ITBIS that the earlier notes credited
     */
    public static CreditNote create(CreateCreditNoteCommand command, Invoice invoice, List<CreditNoteLine> lines,
            InvoiceIssuer issuer, LocalDate issueDate, boolean itbisExcluded, BigDecimal before, UUID createdBy,
            String createdByName) {
        var note = new CreditNote();
        note.id = UUID.randomUUID();
        note.companyId = invoice.getCompanyId();
        note.invoiceId = invoice.getId();
        note.invoiceNumber = invoice.getNumber();
        note.invoiceNcf = invoice.getNcf();
        note.customerId = invoice.getCustomerId();
        note.customerName = invoice.getCustomerName();
        note.customerTaxId = invoice.getCustomerTaxId();
        note.issuerName = Objects.requireNonNull(issuer, "issuer").name();
        note.issuerTaxId = issuer.taxId();
        note.issuerDetails = issuer.details();
        note.itbisExcluded = itbisExcluded;
        note.issueDate = Objects.requireNonNull(issueDate, "issueDate");
        note.reason = Objects.requireNonNull(command.reason(), "reason");
        note.restocked = command.restock();
        note.lines.addAll(lines);
        var amounts = InvoiceCalculator.sum(lines.stream().map(CreditNoteLine::getCredited).map(invoiceLine ->
            new InvoiceCalculator.Amounts(invoiceLine.getSubtotal(), invoiceLine.getDiscount(), invoiceLine.getItbis(),
                invoiceLine.getTotal())).toList());
        note.subtotal = amounts.subtotal();
        note.discount = amounts.discount();
        note.itbis = amounts.itbis();
        note.taxes = invoice.getTaxes().credited(before, note.getNet(), invoice.getNet());
        note.incomeType = invoice.getIncomeType();
        note.total = amounts.total().add(note.taxes.added());
        note.refunded = InvoiceCalculator.ZERO;
        note.idempotencyKey = Objects.requireNonNull(command.idempotencyKey(), "idempotencyKey");
        note.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        note.createdByName = Objects.requireNonNull(createdByName, "createdByName");
        return note;
    }

    public void assignNumber(String number, String ncf) {
        this.number = Objects.requireNonNull(number, "number");
        this.ncf = Objects.requireNonNull(ncf, "ncf");
    }

    public void refund(BigDecimal amount, CashPayment payment) {
        refunded = amount;
        refundMethod = Objects.requireNonNull(payment.method(), "method");
        refundAccountId = Objects.requireNonNull(payment.accountId(), "accountId");
        refundReference = payment.reference();
    }

    public void refundedFrom(CashSession session) {
        cashSessionId = session.getId();
    }

    /** Another e-NCF for one the DGII rejected: it never had fiscal validity. */
    public void replaceRejectedNcf(String ncf) {
        this.ncf = Objects.requireNonNull(ncf, "ncf");
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    @Override public UUID getId() { return id; }
    @Override public long getCompanyId() { return companyId; }
    public String getNumber() { return number; }
    @Override public String getNcf() { return ncf; }
    public UUID getInvoiceId() { return invoiceId; }
    public String getInvoiceNumber() { return invoiceNumber; }
    public String getInvoiceNcf() { return invoiceNcf; }
    public UUID getCustomerId() { return customerId; }
    public String getCustomerName() { return customerName; }
    public String getCustomerTaxId() { return customerTaxId; }
    public String getIssuerName() { return issuerName; }
    public String getIssuerTaxId() { return issuerTaxId; }
    public IssuerDetails getIssuerDetails() { return issuerDetails; }
    public boolean isItbisExcluded() { return Boolean.TRUE.equals(itbisExcluded); }
    public LocalDate getIssueDate() { return issueDate; }
    public String getReason() { return reason; }
    public boolean isRestocked() { return restocked; }
    public List<CreditNoteLine> getLines() { return Collections.unmodifiableList(lines); }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getDiscount() { return discount; }
    public BigDecimal getItbis() { return itbis; }
    public SaleTaxes getTaxes() { return taxes == null ? SaleTaxes.NONE : taxes; }
    public IncomeType getIncomeType() { return incomeType == null ? IncomeType.OPERATIONS : incomeType; }
    /** Amount without ITBIS, tip or other taxes. */
    public BigDecimal getNet() { return subtotal.subtract(discount); }
    @Override public BigDecimal getTotal() { return total; }
    public UUID getCashSessionId() { return cashSessionId; }
    public BigDecimal getRefunded() { return refunded; }
    public PaymentMethod getRefundMethod() { return refundMethod; }
    public UUID getRefundAccountId() { return refundAccountId; }
    public String getRefundReference() { return refundReference; }
    public String getCreatedByName() { return createdByName; }
    public Instant getCreatedAt() { return createdAt; }

    /** Without NCF, customer, reason or amounts. */
    @Override
    public String toString() {
        return "CreditNote[id=" + id + ", companyId=" + companyId + ", invoiceId=" + invoiceId + "]";
    }
}
