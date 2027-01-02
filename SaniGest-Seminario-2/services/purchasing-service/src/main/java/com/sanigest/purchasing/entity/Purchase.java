package com.sanigest.purchasing.entity;

import com.sanigest.purchasing.dtos.command.OpeningPayable;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseLineCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.entity.embeddable.PurchaseLine;
import com.sanigest.purchasing.entity.embeddable.PurchaseTaxes;
import com.sanigest.purchasing.entity.embeddable.Withholding;
import com.sanigest.purchasing.enums.category.AssetCategory;
import com.sanigest.purchasing.enums.category.ExpenseCategory;
import com.sanigest.purchasing.enums.status.PaymentStatus;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.ReceptionStatus;
import com.sanigest.purchasing.enums.type.CostType;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.ReceiptType;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;
import com.sanigest.purchasing.utils.text.SearchText;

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
 * A company's purchase, expense or asset. It always belongs to a single {@code companyId}: every query must filter by
 * it. A draft ({@code DRAFT}) can be edited; a registered one ({@code REGISTERED}) is immutable.
 * <p>
 * {@link PurchaseCalculator} calculates the amounts when the values are assigned. {@code supplierName} and each
 * product's name are stored when writing. {@code concept}, {@code lineCount} and {@code searchText} are derived for the
 * list (they avoid reading each row's lines). {@code paymentStatus} and {@code balance} are moved by the payments in
 * Cuentas por pagar ({@link #applyPayment}) and by the supplier notes ({@link #applyNote}).
 */
@Entity
@Table(name = "purchases")
public class Purchase {

    static final String OPENING_CONCEPT = "Saldo inicial";

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    /** Sequence per company ({@code CMP-000123}); it is assigned on creation and does not change. */
    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PurchaseType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PurchaseStatus status;

    @Column(name = "supplier_id", nullable = false)
    private UUID supplierId;

    @Column(name = "supplier_name", nullable = false, length = 200)
    private String supplierName;

    @Column(name = "document_date", nullable = false)
    private LocalDate documentDate;

    @Column(name = "supplier_invoice_number", length = 50)
    private String supplierInvoiceNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "receipt_type", nullable = false, length = 30)
    private ReceiptType receiptType;

    @Column(length = 13)
    private String ncf;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_condition", nullable = false, length = 20)
    private PaymentCondition paymentCondition;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(length = 1000)
    private String notes;

    /** How it was paid in cash; {@code null} on credit and in those registered before it was requested. */
    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", length = 20)
    private SupplierPaymentMethod paymentMethod;

    /** Money account (Billing Service) it came out of; {@code null} like {@code paymentMethod}. */
    @Column(name = "payment_account_id")
    private UUID paymentAccountId;

    @Column(name = "payment_reference", length = 50)
    private String paymentReference;

    /** What was withheld when paying in cash; on credit each payment carries it ({@link SupplierPayment#getWithholding}). */
    @Embedded
    private Withholding cashWithholding;

    @ElementCollection
    @CollectionTable(name = "purchase_lines", joinColumns = @JoinColumn(name = "purchase_id"))
    @OrderColumn(name = "line_index")
    private List<PurchaseLine> lines = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "reception_status", length = 20)
    private ReceptionStatus receptionStatus;

    /** Typed by hand: only a note. */
    @Column(length = 100)
    private String warehouse;

    /** Catalog Service warehouse; {@code null} as {@code V2__purchase_warehouse.sql} says. */
    @Column(name = "warehouse_id")
    private UUID warehouseId;

    @Enumerated(EnumType.STRING)
    @Column(name = "asset_category", length = 30)
    private AssetCategory assetCategory;

    @Enumerated(EnumType.STRING)
    @Column(name = "expense_category", length = 30)
    private ExpenseCategory expenseCategory;

    @Column(name = "expense_concept", length = 200)
    private String expenseConcept;

    @Column(name = "expense_amount", precision = 18, scale = 2)
    private BigDecimal expenseAmount;

    @Column(name = "expense_itbis_rate", precision = 5, scale = 2)
    private BigDecimal expenseItbisRate;

    /** The 606's expense type; never {@code null} in the table ({@code ck_purchases_dgii}). */
    @Enumerated(EnumType.STRING)
    @Column(name = "cost_type", length = 30)
    private CostType costType;

    /** Part of the amount without ITBIS that is services; the rest is goods ({@link #getGoodsAmount}). */
    @Column(name = "services_amount", precision = 18, scale = 2)
    private BigDecimal servicesAmount;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal subtotal;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal discount;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal itbis;

    /** {@code null} in the records without any of these amounts. */
    @Embedded
    private PurchaseTaxes taxes;

    /** Amount without ITBIS, ITBIS and what {@link PurchaseTaxes#added} adds. */
    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal total;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal balance;

    /** Sum of its credit and debit notes ({@link #applyNote}); {@code null} in earlier records. */
    @Column(precision = 18, scale = 2)
    private BigDecimal credited;

    @Column(precision = 18, scale = 2)
    private BigDecimal debited;

    /** Sum of what was withheld from the supplier in its payments; {@code null} in earlier records. */
    @Column(name = "isr_withheld", precision = 18, scale = 2)
    private BigDecimal isrWithheld;

    @Column(name = "itbis_withheld", precision = 18, scale = 2)
    private BigDecimal itbisWithheld;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", length = 20)
    private PaymentStatus paymentStatus;

    /** The expense's concept or the first line, for the list. */
    @Column(nullable = false, length = 200)
    private String concept;

    @Column(name = "line_count", nullable = false)
    private int lineCount;

    /** Number, concept, lines, supplier and invoice without accents or uppercase ({@link SearchText}). */
    @Column(name = "search_text", nullable = false, columnDefinition = "text")
    private String searchText;

    /** Creation key; unique per company ({@code uk_purchases_company_idempotency_key}). */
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

    protected Purchase() {}

    /**
     * Creates a draft or a registered document from a command already validated by
     * {@code PurchasePolicy}.
     *
     * @param products each product of the lines (purchases), already checked in the catalog
     */
    public static Purchase create(PurchaseCommand command, String number, String supplierName,
            Map<UUID, CatalogProduct> products, UUID idempotencyKey, UUID createdBy) {
        Objects.requireNonNull(command, "command");
        var purchase = new Purchase();
        purchase.id = UUID.randomUUID();
        purchase.companyId = command.companyId();
        purchase.number = Objects.requireNonNull(number, "number");
        purchase.idempotencyKey = idempotencyKey;
        purchase.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        purchase.assign(command, supplierName, products);
        return purchase;
    }

    /**
     * Replaces everything editable in a draft, including the type. The company, the number, the author and the
     * creation date do not change. Hibernate raises the version only if some value is different.
     */
    public void update(PurchaseCommand values, String supplierName, Map<UUID, CatalogProduct> products) {
        if (values.companyId() != companyId) {
            throw new IllegalArgumentException("A record cannot change company");
        }
        if (status != PurchaseStatus.DRAFT) {
            throw new IllegalStateException("A registered record is immutable");
        }
        assign(values, supplierName, products);
    }

    /** What was already owed to a supplier ({@link PurchaseStatus#OPENING_BALANCE}), already validated by {@code OpeningPayablePolicy}. */
    public static Purchase openingBalance(long companyId, OpeningPayable values, Supplier supplier, UUID createdBy) {
        var purchase = new Purchase();
        purchase.id = UUID.randomUUID();
        purchase.companyId = companyId;
        purchase.number = values.number();
        purchase.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        purchase.type = values.type();
        purchase.status = PurchaseStatus.OPENING_BALANCE;
        purchase.supplierId = supplier.getId();
        purchase.supplierName = supplier.getName();
        purchase.documentDate = values.documentDate();
        purchase.supplierInvoiceNumber = values.number();
        purchase.receiptType = ReceiptType.OTRO;
        purchase.paymentCondition = PaymentCondition.CREDIT;
        purchase.dueDate = values.dueDate();
        purchase.concept = OPENING_CONCEPT;
        purchase.subtotal = values.balance().subtract(values.itbis());
        purchase.discount = PurchaseCalculator.ZERO;
        purchase.itbis = values.itbis();
        purchase.total = values.balance();
        purchase.balance = values.balance();
        purchase.paymentStatus = PaymentStatus.PENDING;
        // What decides whether it accepts withholding ISR when paying it, as in a registered document.
        purchase.costType = CostType.defaultFor(purchase.type, null);
        purchase.servicesAmount = purchase.type == PurchaseType.EXPENSE ? purchase.subtotal : PurchaseCalculator.ZERO;
        purchase.searchText = SearchText.join(Stream.of(purchase.number, purchase.supplierName, purchase.concept));
        return purchase;
    }

    private void assign(PurchaseCommand command, String supplierName, Map<UUID, CatalogProduct> products) {
        type = Objects.requireNonNull(command.type(), "type");
        status = Objects.requireNonNull(command.status(), "status");
        supplierId = Objects.requireNonNull(command.supplierId(), "supplierId");
        this.supplierName = Objects.requireNonNull(supplierName, "supplierName");
        documentDate = Objects.requireNonNull(command.documentDate(), "documentDate");
        supplierInvoiceNumber = command.supplierInvoiceNumber();
        receiptType = Objects.requireNonNull(command.receiptType(), "receiptType");
        ncf = command.ncf();
        paymentCondition = Objects.requireNonNull(command.paymentCondition(), "paymentCondition");
        dueDate = command.dueDate();
        notes = command.notes();
        paymentMethod = command.cashPayment().method();
        paymentAccountId = command.cashPayment().accountId();
        paymentReference = command.cashPayment().reference();
        receptionStatus = command.receptionStatus();
        warehouse = command.warehouse();
        warehouseId = command.warehouseId();
        assetCategory = command.assetCategory();

        var newLines = new ArrayList<PurchaseLine>();
        for (PurchaseLineCommand line : command.lines()) {
            var amounts = PurchaseCalculator.calculateLine(line.quantity(), line.unitCost(), line.discountPercent(),
                line.itbisRate());
            var product = line.productId() == null ? null : Objects.requireNonNull(products.get(line.productId()), "product");
            newLines.add(new PurchaseLine(line.productId(), product == null ? null : product.name(),
                product == null ? null : product.categoryId(), line.description(), line.quantity(),
                product == null || line.unit() != null ? line.unit() : product.unit(), line.unitFactor(),
                PurchaseCalculator.roundToCents(line.unitCost()),
                PurchaseCalculator.roundToCents(line.discountPercent()),
                PurchaseCalculator.roundToCents(line.itbisRate()), amounts.subtotal(), amounts.discount(),
                amounts.itbis(),
                amounts.total()));
        }
        // Replace the content (not the list) so that Hibernate tracks the collection.
        lines.clear();
        lines.addAll(newLines);
        lineCount = lines.size();

        PurchaseCalculator.Amounts amounts;
        var expense = command.expense();
        if (expense != null) {
            expenseCategory = expense.category();
            expenseConcept = expense.concept();
            expenseAmount = PurchaseCalculator.roundToCents(expense.amount());
            expenseItbisRate = PurchaseCalculator.roundToCents(expense.itbisRate());
            amounts = PurchaseCalculator.calculateExpense(expense.amount(), expense.itbisRate());
            concept = expense.concept();
        } else {
            expenseCategory = null;
            expenseConcept = null;
            expenseAmount = null;
            expenseItbisRate = null;
            amounts = PurchaseCalculator.sum(newLines.stream().map(purchaseLine -> new PurchaseCalculator.Amounts(
                purchaseLine.getSubtotal(), purchaseLine.getDiscount(), purchaseLine.getItbis(),
                purchaseLine.getTotal())).toList());
            concept = newLines.isEmpty() ? "" : newLines.getFirst().label();
        }
        subtotal = amounts.subtotal();
        discount = amounts.discount();
        itbis = amounts.itbis();
        taxes = command.taxes();
        total = amounts.total().add(taxes.added());
        costType = command.costType() != null ? command.costType() : CostType.defaultFor(type, expenseCategory);
        servicesAmount = command.servicesAmount() != null ? PurchaseCalculator.roundToCents(command.servicesAmount())
            : type == PurchaseType.EXPENSE ? getNetAmount() : PurchaseCalculator.ZERO;

        // Initial balance; the payments move it (applyPayment). A draft creates no obligation.
        if (status == PurchaseStatus.DRAFT) {
            paymentStatus = null;
            balance = PurchaseCalculator.ZERO;
        } else if (paymentCondition == PaymentCondition.CASH) {
            paymentStatus = PaymentStatus.PAID;
            balance = PurchaseCalculator.ZERO;
        } else {
            paymentStatus = PaymentStatus.PENDING;
            balance = total;
        }

        searchText = SearchText.join(Stream.concat(
            Stream.of(number, supplierName, supplierInvoiceNumber, expenseConcept),
            newLines.stream().map(PurchaseLine::label)));
    }

    /**
     * Payable: a document registered on credit or an opening balance. Drafts create no obligation and cash ones start
     * out paid.
     */
    public boolean isPayable() {
        return isOpeningBalance() || status == PurchaseStatus.REGISTERED && paymentCondition == PaymentCondition.CREDIT;
    }

    public boolean isOpeningBalance() {
        return status == PurchaseStatus.OPENING_BALANCE;
    }

    /**
     * Lowers the balance with an already validated payment ({@code 0 < amount <= balance}) and updates the payment
     * status: PARTIAL if a balance is left, PAID if it reaches zero. Hibernate raises the version: an earlier read
     * becomes outdated.
     *
     * @param amount amount with what was withheld: everything is settled with the supplier, even though they receive
     * less money
     */
    public void applyPayment(BigDecimal amount, Withholding withholding) {
        if (!isPayable()) {
            throw new IllegalStateException("Only a credit record receives payments");
        }
        if (amount == null || amount.signum() <= 0 || amount.compareTo(balance) > 0) {
            throw new IllegalArgumentException("The payment must be greater than 0 and not exceed the balance");
        }
        balance = PurchaseCalculator.roundToCents(balance.subtract(amount));
        paymentStatus = balance.signum() == 0 ? PaymentStatus.PAID : PaymentStatus.PARTIAL;
        addWithheld(withholding);
    }

    /** Withholding of the payment of a cash document, which is the document itself. */
    public void withholdInCash(Withholding withholding) {
        if (!isPaidInCash()) {
            throw new IllegalStateException("Only a cash record withholds on registration");
        }
        cashWithholding = withholding;
        addWithheld(withholding);
    }

    private void addWithheld(Withholding withholding) {
        isrWithheld = getIsrWithheld().add(withholding.getIsrAmount());
        itbisWithheld = getItbisWithheld().add(withholding.getItbisAmount());
    }

    /**
     * Applies an already validated supplier note. A credit one first lowers the balance; a debit one raises it if the
     * document is on credit. The invoice's amount does not change: the net is {@link #getNetTotal}.
     *
     * @return the money that moves: what the supplier returns because it had already been paid to them, or what is paid to
     * them for a debit note of a cash document. They never return more than they received: what was withheld did not reach
     * them
     */
    public BigDecimal applyNote(SupplierNoteKind kind, BigDecimal amount) {
        if (status != PurchaseStatus.REGISTERED) {
            throw new IllegalStateException("Only a registered record allows notes");
        }
        if (amount.signum() <= 0 || (kind == SupplierNoteKind.CREDIT && amount.compareTo(getNetTotal()) > 0)) {
            throw new IllegalArgumentException("The note must be greater than 0 and not exceed what is left of the record");
        }
        BigDecimal received = getNetTotal().subtract(balance).subtract(getIsrWithheld()).subtract(getItbisWithheld())
            .max(PurchaseCalculator.ZERO);
        BigDecimal toBalance;
        if (kind == SupplierNoteKind.CREDIT) {
            toBalance = amount.min(balance);
            credited = PurchaseCalculator.roundToCents(getCredited().add(amount));
            balance = PurchaseCalculator.roundToCents(balance.subtract(toBalance));
        } else {
            toBalance = isPayable() ? amount : BigDecimal.ZERO;
            debited = PurchaseCalculator.roundToCents(getDebited().add(amount));
            balance = PurchaseCalculator.roundToCents(balance.add(toBalance));
        }
        paymentStatus = balance.signum() == 0 ? PaymentStatus.PAID
            : balance.compareTo(getNetTotal()) == 0 ? PaymentStatus.PENDING : PaymentStatus.PARTIAL;
        BigDecimal moved = amount.subtract(toBalance);
        return kind == SupplierNoteKind.CREDIT ? moved.min(received) : moved;
    }

    /** Cash document with an amount: its money out is the document itself, without a separate payment. */
    public boolean isPaidInCash() {
        return status == PurchaseStatus.REGISTERED && paymentCondition == PaymentCondition.CASH && total.signum() > 0;
    }

    /** Registered purchase of products: the only one that receives goods. */
    public boolean isReceivable() {
        return status == PurchaseStatus.REGISTERED && type == PurchaseType.PURCHASE;
    }

    /**
     * Updates the status after an already validated receipt of goods. It touches {@code updatedAt} so that
     * Hibernate raises the version between two partial receipts too: an earlier read becomes outdated.
     *
     * @param complete nothing is left pending
     */
    public void applyReception(boolean complete) {
        if (!isReceivable() || receptionStatus == ReceptionStatus.COMPLETE) {
            throw new IllegalStateException("Only a registered purchase with pending goods gets receptions");
        }
        receptionStatus = complete ? ReceptionStatus.COMPLETE : ReceptionStatus.PARTIAL;
        updatedAt = now();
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
    public PurchaseType getType() { return type; }
    public PurchaseStatus getStatus() { return status; }
    public UUID getSupplierId() { return supplierId; }
    public String getSupplierName() { return supplierName; }
    public LocalDate getDocumentDate() { return documentDate; }
    public String getSupplierInvoiceNumber() { return supplierInvoiceNumber; }
    public ReceiptType getReceiptType() { return receiptType; }
    public String getNcf() { return ncf; }
    public PaymentCondition getPaymentCondition() { return paymentCondition; }
    public LocalDate getDueDate() { return dueDate; }
    public String getNotes() { return notes; }
    public SupplierPaymentMethod getPaymentMethod() { return paymentMethod; }
    public UUID getPaymentAccountId() { return paymentAccountId; }
    public String getPaymentReference() { return paymentReference; }
    public List<PurchaseLine> getLines() { return Collections.unmodifiableList(lines); }
    public ReceptionStatus getReceptionStatus() { return receptionStatus; }
    public String getWarehouse() { return warehouse; }
    public UUID getWarehouseId() { return warehouseId; }
    public AssetCategory getAssetCategory() { return assetCategory; }
    public ExpenseCategory getExpenseCategory() { return expenseCategory; }
    public String getExpenseConcept() { return expenseConcept; }
    public BigDecimal getExpenseAmount() { return expenseAmount; }
    public BigDecimal getExpenseItbisRate() { return expenseItbisRate; }
    public CostType getCostType() { return costType; }
    public BigDecimal getServicesAmount() { return servicesAmount; }
    public BigDecimal getGoodsAmount() { return getNetAmount().subtract(servicesAmount); }
    /** Amount without ITBIS, with the discount already applied. */
    public BigDecimal getNetAmount() { return subtotal.subtract(discount); }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getDiscount() { return discount; }
    public BigDecimal getItbis() { return itbis; }
    /** Never {@code null}. */
    public PurchaseTaxes getTaxes() { return taxes == null ? PurchaseTaxes.NONE : taxes; }
    public BigDecimal getTotal() { return total; }
    public BigDecimal getCredited() { return credited == null ? PurchaseCalculator.ZERO : credited; }
    public BigDecimal getDebited() { return debited == null ? PurchaseCalculator.ZERO : debited; }
    public BigDecimal getIsrWithheld() { return isrWithheld == null ? PurchaseCalculator.ZERO : isrWithheld; }
    public BigDecimal getItbisWithheld() { return itbisWithheld == null ? PurchaseCalculator.ZERO : itbisWithheld; }
    /** Empty if nothing was withheld; never {@code null}. */
    public Withholding getCashWithholding() { return cashWithholding == null ? new Withholding() : cashWithholding; }
    /** Total with its supplier notes. */
    public BigDecimal getNetTotal() { return total.add(getDebited()).subtract(getCredited()); }
    public BigDecimal getBalance() { return balance; }
    public PaymentStatus getPaymentStatus() { return paymentStatus; }
    public String getConcept() { return concept; }
    public int getLineCount() { return lineCount; }
    public UUID getIdempotencyKey() { return idempotencyKey; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }

    /** Without NCF, notes or amounts: an accidental log must not record fiscal data. */
    @Override
    public String toString() {
        return "Purchase[id=" + id + ", companyId=" + companyId + ", status=" + status + "]";
    }
}
