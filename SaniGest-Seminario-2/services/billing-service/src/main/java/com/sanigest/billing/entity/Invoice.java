package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.OpeningReceivable;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.InvoiceIssuer;
import com.sanigest.billing.entity.embeddable.InvoiceLine;
import com.sanigest.billing.entity.embeddable.IssuerDetails;
import com.sanigest.billing.entity.embeddable.SaleTaxes;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.status.PaymentStatus;
import com.sanigest.billing.enums.type.IncomeType;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;
import com.sanigest.billing.utils.text.SearchText;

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
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.springframework.data.domain.Persistable;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * A company's sales invoice. It always belongs to a single {@code companyId}: every query must filter by it.
 * A draft ({@code DRAFT}) can be edited; an issued one ({@code ISSUED}) is immutable and has an NCF.
 * <p>
 * {@link InvoiceCalculator} calculates the amounts when the values are assigned, and the total adds {@link SaleTaxes} to them. The customer's name and
 * document, and each product's name and type, are stored when writing. {@code searchText} is derived for the list.
 * Collections ({@link #applyPayment}) and credit notes ({@link #applyCredit}) move
 * {@code paymentStatus} and {@code balance}.
 */
@Entity
@Table(name = "invoices")
public class Invoice implements Persistable<UUID>, FiscalDocument {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    /** Sequential per company ({@code FAC-000123}); assigned on creation (to drafts too) and never changes. */
    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private InvoiceStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "receipt_type", nullable = false, length = 30)
    private InvoiceReceiptType receiptType;

    /** Assigned when issuing ({@code B01}/{@code B02} + 8 digits; electronic, {@code E31}/{@code E32} + 10); {@code null} in drafts. */
    @Column(length = 13)
    private String ncf;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "customer_name", nullable = false, length = 200)
    private String customerName;

    @Column(name = "customer_tax_id", length = 11)
    private String customerTaxId;

    /** The company's name and RNC when issuing; {@code null} in drafts and in those issued before they were stored. */
    @Column(name = "issuer_name", length = 255)
    private String issuerName;

    @Column(name = "issuer_tax_id", length = 11)
    private String issuerTaxId;

    /** Like the name; {@code null} also in those from before they were stored. */
    @Embedded
    private IssuerDetails issuerDetails;

    /** Expiry of the NCF sequence, which the printed invoice must show; {@code null} if it does not expire. */
    @Column(name = "ncf_expires_on")
    private LocalDate ncfExpiresOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_condition", nullable = false, length = 20)
    private PaymentCondition paymentCondition;

    @Column(name = "issue_date", nullable = false)
    private LocalDate issueDate;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(length = 1000)
    private String notes;

    /** Catalog Service warehouse the goods leave from; {@code null} as {@code V2__invoice_warehouse.sql} says. */
    @Column(name = "warehouse_id")
    private UUID warehouseId;

    /** How a cash sale was collected; {@code null} on credit and in those issued before it was requested. */
    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", length = 20)
    private PaymentMethod paymentMethod;

    /** Money account that received the cash sale; {@code null} like {@code paymentMethod}. */
    @Column(name = "payment_account_id")
    private UUID paymentAccountId;

    @Column(name = "payment_reference", length = 50)
    private String paymentReference;

    /** Cash register shift that received the cash of a cash sale; {@code null} if it did not go into any. */
    @Column(name = "cash_session_id")
    private UUID cashSessionId;

    /** Quote it came from; {@code null} if it was invoiced directly. */
    @Column(name = "quote_id")
    private UUID quoteId;

    @Column(name = "quote_number", length = 30)
    private String quoteNumber;

    /** Recurring invoice that created the draft; {@code null} in the others. */
    @Column(name = "recurring_invoice_id")
    private UUID recurringInvoiceId;

    @ElementCollection
    @CollectionTable(name = "invoice_lines", joinColumns = @JoinColumn(name = "invoice_id"))
    @OrderColumn(name = "line_index")
    private List<InvoiceLine> lines = new ArrayList<>();

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal subtotal;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal discount;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal itbis;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal total;

    /** Added into {@code total}. */
    @Embedded
    private SaleTaxes taxes;

    /** {@code null} in those from before it was requested: from operations. */
    @Enumerated(EnumType.STRING)
    @Column(name = "income_type", length = 20)
    private IncomeType incomeType;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal balance;

    /** Sum of its credit notes; {@code null} if it has none. */
    @Column(precision = 18, scale = 2)
    private BigDecimal credited;

    /** Sum of what the customer withheld in their payments; {@code null} if they withheld nothing. */
    @Column(name = "isr_withheld", precision = 18, scale = 2)
    private BigDecimal isrWithheld;

    @Column(name = "itbis_withheld", precision = 18, scale = 2)
    private BigDecimal itbisWithheld;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", length = 20)
    private PaymentStatus paymentStatus;

    /** Number, NCF and customer without accents or uppercase ({@link SearchText}). */
    @Column(name = "search_text", nullable = false, columnDefinition = "text")
    private String searchText;

    /** Creation key; unique per company ({@code uk_invoices_company_idempotency_key}). */
    @Column(name = "idempotency_key", updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected Invoice() {}

    /**
     * The id comes assigned, so without this Spring Data would do a {@code merge} and a repeated creation could
     * overwrite the existing invoice. With this it is always an INSERT and the primary key rejects it.
     */
    @Override
    public boolean isNew() {
        return createdAt == null;
    }

    /**
     * Creates a draft or an issued invoice from a command already validated by {@code InvoicePolicy}.
     *
     * @param ncf      NCF assigned if it is issued; {@code null} for a draft
     * @param products catalog item of each product on the lines, already checked
     */
    public static Invoice create(UUID id, InvoiceCommand command, String number, String ncf, InvoiceCustomer customer,
            Map<UUID, CatalogItem> products, UUID idempotencyKey, UUID createdBy) {
        Objects.requireNonNull(command, "command");
        var invoice = new Invoice();
        invoice.id = Objects.requireNonNull(id, "id");
        invoice.companyId = command.companyId();
        invoice.number = Objects.requireNonNull(number, "number");
        invoice.idempotencyKey = idempotencyKey;
        invoice.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        invoice.assign(command, ncf, customer, products);
        return invoice;
    }

    /**
     * Replaces everything editable in a draft (also to issue it). The company, the number, the author and the creation
     * date do not change. Hibernate raises the version only if some value is different.
     */
    public void update(InvoiceCommand values, String ncf, InvoiceCustomer customer, Map<UUID, CatalogItem> products) {
        if (values.companyId() != companyId) {
            throw new IllegalArgumentException("An invoice cannot change company");
        }
        if (status != InvoiceStatus.DRAFT) {
            throw new IllegalStateException("An issued invoice is immutable");
        }
        assign(values, ncf, customer, products);
    }

    /**
     * What a customer already owed ({@link InvoiceStatus#OPENING_BALANCE}), already validated by
     * {@code OpeningReceivablePolicy}. {@code number} is the one the invoice had; {@code receiptType} means nothing: the
     * column is required.
     */
    public static Invoice openingBalance(long companyId, OpeningReceivable values, InvoiceCustomer customer, UUID createdBy) {
        var invoice = new Invoice();
        invoice.id = UUID.randomUUID();
        invoice.companyId = companyId;
        invoice.number = values.number();
        invoice.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        invoice.status = InvoiceStatus.OPENING_BALANCE;
        invoice.receiptType = InvoiceReceiptType.CONSUMIDOR_FINAL;
        invoice.customerId = customer.id();
        invoice.customerName = customer.name();
        invoice.customerTaxId = customer.taxId();
        invoice.paymentCondition = PaymentCondition.CREDIT;
        invoice.issueDate = values.issueDate();
        invoice.dueDate = values.dueDate();
        invoice.subtotal = values.balance().subtract(values.itbis());
        invoice.discount = InvoiceCalculator.ZERO;
        invoice.itbis = values.itbis();
        invoice.total = values.balance();
        invoice.balance = values.balance();
        invoice.paymentStatus = PaymentStatus.PENDING;
        invoice.searchText = SearchText.join(Stream.of(invoice.number, invoice.customerName));
        return invoice;
    }

    private void assign(InvoiceCommand command, String ncf, InvoiceCustomer customer, Map<UUID, CatalogItem> products) {
        status = Objects.requireNonNull(command.status(), "status");
        if ((status == InvoiceStatus.ISSUED) != (ncf != null)) {
            throw new IllegalArgumentException("Only an issued invoice has an NCF");
        }
        this.ncf = ncf;
        receiptType = Objects.requireNonNull(command.receiptType(), "receiptType");
        customerId = Objects.requireNonNull(command.customerId(), "customerId");
        customerName = Objects.requireNonNull(customer, "customer").name();
        customerTaxId = customer.taxId();
        paymentCondition = Objects.requireNonNull(command.paymentCondition(), "paymentCondition");
        issueDate = Objects.requireNonNull(command.issueDate(), "issueDate");
        dueDate = command.dueDate();
        notes = command.notes();
        warehouseId = command.warehouseId();
        paymentMethod = command.cashPayment().method();
        paymentAccountId = command.cashPayment().accountId();
        paymentReference = command.cashPayment().reference();

        var newLines = command.lines().stream().map(line -> InvoiceLine.of(line, products.get(line.productId())))
            .toList();
        // Replace the content (not the list) so that Hibernate tracks the collection.
        lines.clear();
        lines.addAll(newLines);

        var amounts = InvoiceLine.sum(newLines);
        subtotal = amounts.subtotal();
        discount = amounts.discount();
        itbis = amounts.itbis();
        taxes = command.taxes();
        incomeType = command.incomeType();
        total = amounts.total().add(taxes.added());

        // Initial balance; collections move it (applyPayment). A draft does not generate a receivable.
        if (status == InvoiceStatus.DRAFT) {
            paymentStatus = null;
            balance = InvoiceCalculator.ZERO;
        } else if (paymentCondition == PaymentCondition.CASH) {
            paymentStatus = PaymentStatus.PAID;
            balance = InvoiceCalculator.ZERO;
        } else {
            paymentStatus = PaymentStatus.PENDING;
            balance = total;
        }

        searchText = SearchText.join(Stream.of(number, ncf, customerName));
    }

    public void receivedIn(CashSession session) {
        cashSessionId = session.getId();
    }

    /** Sets the quote it comes from: its prices are honored when editing and issuing it. */
    public void fromQuote(Quote quote) {
        quoteId = quote.getId();
        quoteNumber = quote.getNumber();
    }

    /** Sets the recurring invoice that created it: its prices are honored when editing and issuing it. */
    public void fromRecurring(RecurringInvoice recurring) {
        recurringInvoiceId = recurring.getId();
    }

    /** Sets who issues it. Call it in the transaction that issues it, before saving it. */
    public void issuedBy(InvoiceIssuer issuer) {
        if (status != InvoiceStatus.ISSUED) {
            throw new IllegalStateException("A draft has no issuer");
        }
        issuerName = issuer.name();
        issuerTaxId = issuer.taxId();
        issuerDetails = issuer.details();
    }

    public void ncfExpiresOn(LocalDate date) {
        ncfExpiresOn = date;
    }

    /**
     * Another e-NCF for an electronic invoice the DGII rejected, with the customer's current data (the usual cause of the
     * rejection). It is the only thing that changes in an issued one: the rejected one never had fiscal validity.
     */
    public void replaceRejectedNcf(String ncf, InvoiceCustomer customer) {
        if (status != InvoiceStatus.ISSUED || !customer.id().equals(customerId)) {
            throw new IllegalStateException("Only an issued invoice is resent, to the same customer");
        }
        this.ncf = Objects.requireNonNull(ncf, "ncf");
        customerName = customer.name();
        customerTaxId = customer.taxId();
        searchText = SearchText.join(Stream.of(number, ncf, customerName));
    }

    /**
     * Receivable: invoice issued on credit or opening balance. Cash ones are born paid and drafts do not generate a
     * receivable.
     */
    public boolean isReceivable() {
        return isOpeningBalance() || status == InvoiceStatus.ISSUED && paymentCondition == PaymentCondition.CREDIT;
    }

    public boolean isOpeningBalance() {
        return status == InvoiceStatus.OPENING_BALANCE;
    }

    /**
     * Lowers the balance with an already validated collection ({@code 0 < amount <= balance}) and updates the payment
     * status: PARTIAL if there is a balance left, PAID if it reaches zero. Hibernate raises the version: an earlier
     * read becomes outdated.
     */
    public void applyPayment(BigDecimal amount) {
        if (!isReceivable()) {
            throw new IllegalStateException("Only an invoice issued on credit receives collections");
        }
        if (amount == null || amount.signum() <= 0 || amount.compareTo(balance) > 0) {
            throw new IllegalArgumentException("The collection must be greater than 0 and not exceed the balance");
        }
        balance = InvoiceCalculator.roundToCents(balance.subtract(amount));
        paymentStatus = balance.signum() == 0 ? PaymentStatus.PAID : PaymentStatus.PARTIAL;
    }

    /** A collection with what the customer withheld, which settles the invoice even though that money does not come in. */
    public void applyPayment(Payment payment) {
        applyPayment(payment.getAmount());
        isrWithheld = getIsrWithheld().add(payment.getIsrWithheld());
        itbisWithheld = getItbisWithheld().add(payment.getItbisWithheld());
    }

    /**
     * Applies a credit note: it first lowers the outstanding balance; what exceeds it was already
     * collected.
     *
     * @return what has to be refunded to the customer
     */
    public BigDecimal applyCredit(BigDecimal amount) {
        if (status != InvoiceStatus.ISSUED) {
            throw new IllegalStateException("Only an issued invoice allows credit notes");
        }
        if (amount == null || amount.signum() <= 0 || amount.compareTo(getNetTotal()) > 0) {
            throw new IllegalArgumentException("The note must be greater than 0 and not exceed the invoiced amount");
        }
        BigDecimal received = getCollected().subtract(getIsrWithheld()).subtract(getItbisWithheld())
            .max(InvoiceCalculator.ZERO);
        BigDecimal applied = amount.min(balance);
        credited = InvoiceCalculator.roundToCents(getCredited().add(amount));
        balance = InvoiceCalculator.roundToCents(balance.subtract(applied));
        paymentStatus = balance.signum() == 0 ? PaymentStatus.PAID
            : balance.compareTo(getNetTotal()) == 0 ? PaymentStatus.PENDING : PaymentStatus.PARTIAL;
        // What the customer withheld never came in: it is not refunded to them.
        return InvoiceCalculator.roundToCents(amount.subtract(applied).min(received));
    }

    /** PostgreSQL stores microseconds: truncating prevents a write's response from differing from the GET's. */
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    @PrePersist
    void onCreate() {
        Instant now = now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = now();
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public String getNumber() { return number; }
    public InvoiceStatus getStatus() { return status; }
    public InvoiceReceiptType getReceiptType() { return receiptType; }
    public String getNcf() { return ncf; }
    public UUID getCustomerId() { return customerId; }
    public String getCustomerName() { return customerName; }
    public String getCustomerTaxId() { return customerTaxId; }
    public String getIssuerName() { return issuerName; }
    public String getIssuerTaxId() { return issuerTaxId; }
    public IssuerDetails getIssuerDetails() { return issuerDetails; }
    public LocalDate getNcfExpiresOn() { return ncfExpiresOn; }
    public PaymentCondition getPaymentCondition() { return paymentCondition; }
    public LocalDate getIssueDate() { return issueDate; }
    public LocalDate getDueDate() { return dueDate; }
    public String getNotes() { return notes; }
    public UUID getWarehouseId() { return warehouseId; }
    public PaymentMethod getPaymentMethod() { return paymentMethod; }
    public UUID getPaymentAccountId() { return paymentAccountId; }
    public String getPaymentReference() { return paymentReference; }
    public UUID getQuoteId() { return quoteId; }
    public String getQuoteNumber() { return quoteNumber; }
    public UUID getRecurringInvoiceId() { return recurringInvoiceId; }
    public List<InvoiceLine> getLines() { return Collections.unmodifiableList(lines); }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getDiscount() { return discount; }
    public BigDecimal getItbis() { return itbis; }
    public SaleTaxes getTaxes() { return taxes == null ? SaleTaxes.NONE : taxes; }
    public IncomeType getIncomeType() { return incomeType == null ? IncomeType.OPERATIONS : incomeType; }
    /** Amount without ITBIS, tip or other taxes. */
    public BigDecimal getNet() { return subtotal.subtract(discount); }
    public BigDecimal getTotal() { return total; }
    public BigDecimal getBalance() { return balance; }
    public UUID getCashSessionId() { return cashSessionId; }
    public BigDecimal getCredited() { return credited == null ? InvoiceCalculator.ZERO : credited; }
    public BigDecimal getIsrWithheld() { return isrWithheld == null ? InvoiceCalculator.ZERO : isrWithheld; }
    public BigDecimal getItbisWithheld() { return itbisWithheld == null ? InvoiceCalculator.ZERO : itbisWithheld; }
    /** Total minus its credit notes. */
    public BigDecimal getNetTotal() { return total.subtract(getCredited()); }
    /** What was collected and kept: without what credit notes refunded. */
    public BigDecimal getCollected() {
        return status == InvoiceStatus.DRAFT ? InvoiceCalculator.ZERO : getNetTotal().subtract(balance);
    }
    public PaymentStatus getPaymentStatus() { return paymentStatus; }
    public UUID getIdempotencyKey() { return idempotencyKey; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }

    /** Without NCF, customer, notes or amounts: an accidental log must not record fiscal data. */
    @Override
    public String toString() {
        return "Invoice[id=" + id + ", companyId=" + companyId + ", status=" + status + "]";
    }
}
