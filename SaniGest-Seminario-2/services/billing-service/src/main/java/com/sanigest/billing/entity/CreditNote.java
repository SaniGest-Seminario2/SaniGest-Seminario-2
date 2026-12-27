package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.CashPayment;
import com.sanigest.billing.dtos.CreateCreditNoteCommand;
import com.sanigest.billing.dtos.InvoiceIssuer;
import com.sanigest.billing.enums.IncomeType;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.policy.InvoiceCalculator;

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
 * Nota de crédito sobre una factura emitida: la reduce en todo o en parte. Inmutable, salvo el e-NCF de una que la DGII
 * rechazó. Pertenece a un único {@code companyId}: toda consulta filtra por él. El saldo de la factura lo mueve
 * {@link Invoice#applyCredit} en la misma transacción.
 */
@Entity
@Table(name = "credit_notes")
public class CreditNote implements FiscalDocument {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    /** Correlativo por empresa ({@code NC-000001}). */
    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    /** {@code B04} + 8 dígitos; electrónica, {@code E34} + 10. */
    @Column(nullable = false, length = 13)
    private String ncf;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    @Column(name = "invoice_number", nullable = false, updatable = false, length = 20)
    private String invoiceNumber;

    /** NCF de la factura que modifica. */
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

    /** {@code null} en las anteriores a guardarlos. */
    @Embedded
    private IssuerDetails issuerDetails;

    @Column(name = "issue_date", nullable = false, updatable = false)
    private LocalDate issueDate;

    @Column(nullable = false, updatable = false, length = 500)
    private String reason;

    /** Si los productos volvieron al inventario. */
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

    /** Los de la factura en proporción a lo acreditado, sumados en {@code total}. */
    @Embedded
    private SaleTaxes taxes;

    /** El de la factura; {@code null} en las anteriores a pedirlo. */
    @Enumerated(EnumType.STRING)
    @Column(name = "income_type", updatable = false, length = 20)
    private IncomeType incomeType;

    /** Emitida a más de 30 días de la factura: no devuelve el ITBIS. {@code null} en las anteriores a esta regla. */
    @Column(name = "itbis_excluded", updatable = false)
    private Boolean itbisExcluded;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal total;

    /** Parte del total que se devolvió en dinero; el resto bajó el saldo pendiente. */
    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal refunded;

    /** Cómo y de qué cuenta salió la devolución; {@code null} si no hubo. */
    @Enumerated(EnumType.STRING)
    @Column(name = "refund_method", updatable = false, length = 20)
    private PaymentMethod refundMethod;

    @Column(name = "refund_account_id", updatable = false)
    private UUID refundAccountId;

    @Column(name = "refund_reference", updatable = false, length = 50)
    private String refundReference;

    /** Turno de caja del que salió el efectivo devuelto; {@code null} si no salió de ninguno. */
    @Column(name = "cash_session_id", updatable = false)
    private UUID cashSessionId;

    /** Clave del registro; única por empresa (índice en db/credit-notes.sql). */
    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    /** Nombre visible del autor al registrar. */
    @Column(name = "created_by_name", nullable = false, updatable = false, length = 200)
    private String createdByName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected CreditNote() {}

    /**
     * A partir de un comando ya validado contra la factura. Falta aplicarla ({@link #refund}) y numerarla
     * ({@link #number}).
     *
     * @param before importe sin ITBIS que acreditaron las notas anteriores
     */
    public static CreditNote create(CreateCreditNoteCommand c, Invoice invoice, List<CreditNoteLine> lines,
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
        note.reason = Objects.requireNonNull(c.reason(), "reason");
        note.restocked = c.restock();
        note.lines.addAll(lines);
        var amounts = InvoiceCalculator.sum(lines.stream().map(CreditNoteLine::getCredited).map(l ->
            new InvoiceCalculator.Amounts(l.getSubtotal(), l.getDiscount(), l.getItbis(), l.getTotal())).toList());
        note.subtotal = amounts.subtotal();
        note.discount = amounts.discount();
        note.itbis = amounts.itbis();
        note.taxes = invoice.getTaxes().credited(before, note.getNet(), invoice.getNet());
        note.incomeType = invoice.getIncomeType();
        note.total = amounts.total().add(note.taxes.added());
        note.refunded = InvoiceCalculator.ZERO;
        note.idempotencyKey = Objects.requireNonNull(c.idempotencyKey(), "idempotencyKey");
        note.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        note.createdByName = Objects.requireNonNull(createdByName, "createdByName");
        return note;
    }

    public void number(String number, String ncf) {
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

    /** Otro e-NCF para una que la DGII rechazó: nunca tuvo validez fiscal. */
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
    /** Importe sin ITBIS, propina ni otros impuestos. */
    public BigDecimal getNet() { return subtotal.subtract(discount); }
    @Override public BigDecimal getTotal() { return total; }
    public UUID getCashSessionId() { return cashSessionId; }
    public BigDecimal getRefunded() { return refunded; }
    public PaymentMethod getRefundMethod() { return refundMethod; }
    public UUID getRefundAccountId() { return refundAccountId; }
    public String getRefundReference() { return refundReference; }
    public String getCreatedByName() { return createdByName; }
    public Instant getCreatedAt() { return createdAt; }

    /** Sin NCF, cliente, motivo ni importes. */
    @Override
    public String toString() {
        return "CreditNote[id=" + id + ", companyId=" + companyId + ", invoiceId=" + invoiceId + "]";
    }
}
