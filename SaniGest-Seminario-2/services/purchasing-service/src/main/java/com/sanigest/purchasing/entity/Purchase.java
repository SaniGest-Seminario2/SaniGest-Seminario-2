package com.sanigest.purchasing.entity;

import com.sanigest.purchasing.dtos.OpeningPayable;
import com.sanigest.purchasing.dtos.PurchaseCommand;
import com.sanigest.purchasing.dtos.PurchaseLineCommand;
import com.sanigest.purchasing.enums.AssetCategory;
import com.sanigest.purchasing.enums.CostType;
import com.sanigest.purchasing.enums.ExpenseCategory;
import com.sanigest.purchasing.enums.PaymentCondition;
import com.sanigest.purchasing.enums.PaymentStatus;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.enums.ReceiptType;
import com.sanigest.purchasing.enums.ReceptionStatus;
import com.sanigest.purchasing.enums.SupplierNoteKind;
import com.sanigest.purchasing.enums.SupplierPaymentMethod;
import com.sanigest.purchasing.policy.PurchaseCalculator;
import com.sanigest.purchasing.utils.SearchText;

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
 * Compra, gasto o activo de una empresa. Pertenece siempre a un único {@code companyId}: toda consulta debe filtrar
 * por él. Un borrador ({@code DRAFT}) se edita; un registro ({@code REGISTERED}) es inmutable.
 * <p>
 * Los importes los calcula {@link PurchaseCalculator} al asignar los valores. {@code supplierName} y el nombre de cada
 * producto se guardan al escribir. {@code concept}, {@code lineCount} y {@code searchText} son derivados para el
 * listado (evitan leer las líneas de cada fila). {@code paymentStatus} y {@code balance} los mueven los pagos de Cuentas
 * por pagar ({@link #applyPayment}) y las notas de proveedores ({@link #applyNote}).
 */
@Entity
@Table(name = "purchases")
public class Purchase {

    static final String OPENING_CONCEPT = "Saldo inicial";

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    /** Correlativo por empresa ({@code CMP-000123}); se asigna en el alta y no cambia. */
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

    /** Cómo se pagó de contado; {@code null} a crédito y en los registrados antes de pedirlo. */
    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", length = 20)
    private SupplierPaymentMethod paymentMethod;

    /** Cuenta de dinero (Billing Service) de la que salió; {@code null} como {@code paymentMethod}. */
    @Column(name = "payment_account_id")
    private UUID paymentAccountId;

    @Column(name = "payment_reference", length = 50)
    private String paymentReference;

    /** Lo retenido al pagar de contado; a crédito lo lleva cada pago ({@link SupplierPayment#getWithholding}). */
    @Embedded
    private Withholding cashWithholding;

    @ElementCollection
    @CollectionTable(name = "purchase_lines", joinColumns = @JoinColumn(name = "purchase_id"))
    @OrderColumn(name = "line_index")
    private List<PurchaseLine> lines = new ArrayList<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "reception_status", length = 20)
    private ReceptionStatus receptionStatus;

    @Column(length = 100)
    private String warehouse;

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

    /** Tipo de gasto del 606; los registros anteriores toman el habitual en db/purchases.sql. */
    @Enumerated(EnumType.STRING)
    @Column(name = "cost_type", length = 30)
    private CostType costType;

    /** Parte del importe sin ITBIS que son servicios; el resto son bienes ({@link #getGoodsAmount}). */
    @Column(name = "services_amount", precision = 18, scale = 2)
    private BigDecimal servicesAmount;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal subtotal;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal discount;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal itbis;

    /** {@code null} en los registros sin ninguno de estos importes. */
    @Embedded
    private PurchaseTaxes taxes;

    /** Importe sin ITBIS, ITBIS y lo que suman {@link PurchaseTaxes#added}. */
    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal total;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal balance;

    /** Suma de sus notas de crédito y de débito ({@link #applyNote}); {@code null} en los registros anteriores. */
    @Column(precision = 18, scale = 2)
    private BigDecimal credited;

    @Column(precision = 18, scale = 2)
    private BigDecimal debited;

    /** Suma de lo retenido al proveedor en sus pagos; {@code null} en los registros anteriores. */
    @Column(name = "isr_withheld", precision = 18, scale = 2)
    private BigDecimal isrWithheld;

    @Column(name = "itbis_withheld", precision = 18, scale = 2)
    private BigDecimal itbisWithheld;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", length = 20)
    private PaymentStatus paymentStatus;

    /** Concepto del gasto o primera línea, para el listado. */
    @Column(nullable = false, length = 200)
    private String concept;

    @Column(name = "line_count", nullable = false)
    private int lineCount;

    /** Número, concepto, líneas, proveedor y factura sin acentos ni mayúsculas ({@link SearchText}). */
    @Column(name = "search_text", nullable = false, columnDefinition = "text")
    private String searchText;

    /** Clave del alta; única por empresa (índice parcial en db/purchases.sql). */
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
     * Crea un borrador o registro a partir de un comando ya validado por {@code PurchasePolicy}.
     *
     * @param productNames nombre de cada producto de las líneas (compras), ya comprobados en el catálogo
     */
    public static Purchase create(PurchaseCommand command, String number, String supplierName,
            Map<UUID, String> productNames, UUID idempotencyKey, UUID createdBy) {
        Objects.requireNonNull(command, "command");
        var purchase = new Purchase();
        purchase.id = UUID.randomUUID();
        purchase.companyId = command.companyId();
        purchase.number = Objects.requireNonNull(number, "number");
        purchase.idempotencyKey = idempotencyKey;
        purchase.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        purchase.assign(command, supplierName, productNames);
        return purchase;
    }

    /**
     * Reemplaza todo lo editable de un borrador, incluido el tipo. La empresa, el número, el autor y la fecha de alta
     * no cambian. Hibernate sube la versión solo si algún valor es distinto.
     */
    public void update(PurchaseCommand values, String supplierName, Map<UUID, String> productNames) {
        if (values.companyId() != companyId) {
            throw new IllegalArgumentException("Un registro no puede cambiar de empresa");
        }
        if (status != PurchaseStatus.DRAFT) {
            throw new IllegalStateException("Un registro es inmutable");
        }
        assign(values, supplierName, productNames);
    }

    /** Lo que ya se le debía a un proveedor ({@link PurchaseStatus#OPENING_BALANCE}), ya validado por {@code OpeningPayablePolicy}. */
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
        // Lo que decide si admite retener ISR al pagarlo, como en un registro.
        purchase.costType = CostType.defaultFor(purchase.type, null);
        purchase.servicesAmount = purchase.type == PurchaseType.EXPENSE ? purchase.subtotal : PurchaseCalculator.ZERO;
        purchase.searchText = SearchText.join(Stream.of(purchase.number, purchase.supplierName, purchase.concept));
        return purchase;
    }

    private void assign(PurchaseCommand c, String supplierName, Map<UUID, String> productNames) {
        type = Objects.requireNonNull(c.type(), "type");
        status = Objects.requireNonNull(c.status(), "status");
        supplierId = Objects.requireNonNull(c.supplierId(), "supplierId");
        this.supplierName = Objects.requireNonNull(supplierName, "supplierName");
        documentDate = Objects.requireNonNull(c.documentDate(), "documentDate");
        supplierInvoiceNumber = c.supplierInvoiceNumber();
        receiptType = Objects.requireNonNull(c.receiptType(), "receiptType");
        ncf = c.ncf();
        paymentCondition = Objects.requireNonNull(c.paymentCondition(), "paymentCondition");
        dueDate = c.dueDate();
        notes = c.notes();
        paymentMethod = c.cashPayment().method();
        paymentAccountId = c.cashPayment().accountId();
        paymentReference = c.cashPayment().reference();
        receptionStatus = c.receptionStatus();
        warehouse = c.warehouse();
        assetCategory = c.assetCategory();

        var newLines = new ArrayList<PurchaseLine>();
        for (PurchaseLineCommand line : c.lines()) {
            var amounts = PurchaseCalculator.line(line.quantity(), line.unitCost(), line.discountPercent(),
                line.itbisRate());
            String productName = line.productId() == null ? null
                : Objects.requireNonNull(productNames.get(line.productId()), "productName");
            newLines.add(new PurchaseLine(line.productId(), productName, line.description(), line.quantity(),
                PurchaseCalculator.round2(line.unitCost()), PurchaseCalculator.round2(line.discountPercent()),
                PurchaseCalculator.round2(line.itbisRate()), amounts.subtotal(), amounts.discount(), amounts.itbis(),
                amounts.total()));
        }
        // Reemplazar el contenido (no la lista) para que Hibernate siga la colección.
        lines.clear();
        lines.addAll(newLines);
        lineCount = lines.size();

        PurchaseCalculator.Amounts amounts;
        var expense = c.expense();
        if (expense != null) {
            expenseCategory = expense.category();
            expenseConcept = expense.concept();
            expenseAmount = PurchaseCalculator.round2(expense.amount());
            expenseItbisRate = PurchaseCalculator.round2(expense.itbisRate());
            amounts = PurchaseCalculator.expense(expense.amount(), expense.itbisRate());
            concept = expense.concept();
        } else {
            expenseCategory = null;
            expenseConcept = null;
            expenseAmount = null;
            expenseItbisRate = null;
            amounts = PurchaseCalculator.sum(newLines.stream().map(l -> new PurchaseCalculator.Amounts(
                l.getSubtotal(), l.getDiscount(), l.getItbis(), l.getTotal())).toList());
            concept = newLines.isEmpty() ? "" : newLines.getFirst().label();
        }
        subtotal = amounts.subtotal();
        discount = amounts.discount();
        itbis = amounts.itbis();
        taxes = c.taxes();
        total = amounts.total().add(taxes.added());
        costType = c.costType() != null ? c.costType() : CostType.defaultFor(type, expenseCategory);
        servicesAmount = c.servicesAmount() != null ? PurchaseCalculator.round2(c.servicesAmount())
            : type == PurchaseType.EXPENSE ? getNetAmount() : PurchaseCalculator.ZERO;

        // Saldo inicial; lo mueven los pagos (applyPayment). Un borrador no genera obligación.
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
     * Cuenta por pagar: un registro a crédito o un saldo inicial. Los borradores no generan obligación y los de contado
     * nacen pagados.
     */
    public boolean isPayable() {
        return isOpeningBalance() || status == PurchaseStatus.REGISTERED && paymentCondition == PaymentCondition.CREDIT;
    }

    public boolean isOpeningBalance() {
        return status == PurchaseStatus.OPENING_BALANCE;
    }

    /**
     * Baja el saldo con un pago ya validado ({@code 0 < amount <= balance}) y actualiza el estado de pago: PARTIAL si
     * queda saldo, PAID si llega a cero. Hibernate sube la versión: una lectura previa queda desactualizada.
     *
     * @param amount importe con lo retenido: al proveedor se le salda todo, aunque reciba menos dinero
     */
    public void applyPayment(BigDecimal amount, Withholding withholding) {
        if (!isPayable()) {
            throw new IllegalStateException("Solo un registro a crédito recibe pagos");
        }
        if (amount == null || amount.signum() <= 0 || amount.compareTo(balance) > 0) {
            throw new IllegalArgumentException("El pago debe ser mayor que 0 y no superar el saldo");
        }
        balance = PurchaseCalculator.round2(balance.subtract(amount));
        paymentStatus = balance.signum() == 0 ? PaymentStatus.PAID : PaymentStatus.PARTIAL;
        addWithheld(withholding);
    }

    /** Retención del pago de un registro de contado, que es el propio registro. */
    public void withholdInCash(Withholding withholding) {
        if (!isPaidInCash()) {
            throw new IllegalStateException("Solo un registro de contado retiene al registrarse");
        }
        cashWithholding = withholding;
        addWithheld(withholding);
    }

    private void addWithheld(Withholding withholding) {
        isrWithheld = getIsrWithheld().add(withholding.getIsrAmount());
        itbisWithheld = getItbisWithheld().add(withholding.getItbisAmount());
    }

    /**
     * Aplica una nota de proveedor ya validada. Una de crédito baja primero el saldo; una de débito lo sube si el registro
     * es a crédito. El importe de la factura no cambia: el neto es {@link #getNetTotal}.
     *
     * @return el dinero que se mueve: lo que el proveedor devuelve porque ya se le había pagado, o lo que se le paga por una
     *         nota de débito de un registro de contado. Nunca devuelve más de lo que recibió: lo retenido no le llegó
     */
    public BigDecimal applyNote(SupplierNoteKind kind, BigDecimal amount) {
        if (status != PurchaseStatus.REGISTERED) {
            throw new IllegalStateException("Solo un registro admite notas");
        }
        if (amount.signum() <= 0 || (kind == SupplierNoteKind.CREDIT && amount.compareTo(getNetTotal()) > 0)) {
            throw new IllegalArgumentException("La nota debe ser mayor que 0 y no superar lo que queda del registro");
        }
        BigDecimal received = getNetTotal().subtract(balance).subtract(getIsrWithheld()).subtract(getItbisWithheld())
            .max(PurchaseCalculator.ZERO);
        BigDecimal toBalance;
        if (kind == SupplierNoteKind.CREDIT) {
            toBalance = amount.min(balance);
            credited = PurchaseCalculator.round2(getCredited().add(amount));
            balance = PurchaseCalculator.round2(balance.subtract(toBalance));
        } else {
            toBalance = isPayable() ? amount : BigDecimal.ZERO;
            debited = PurchaseCalculator.round2(getDebited().add(amount));
            balance = PurchaseCalculator.round2(balance.add(toBalance));
        }
        paymentStatus = balance.signum() == 0 ? PaymentStatus.PAID
            : balance.compareTo(getNetTotal()) == 0 ? PaymentStatus.PENDING : PaymentStatus.PARTIAL;
        BigDecimal moved = amount.subtract(toBalance);
        return kind == SupplierNoteKind.CREDIT ? moved.min(received) : moved;
    }

    /** Registro de contado con importe: su salida de dinero es el propio registro, sin pago aparte. */
    public boolean isPaidInCash() {
        return status == PurchaseStatus.REGISTERED && paymentCondition == PaymentCondition.CASH && total.signum() > 0;
    }

    /** Compra de productos registrada: la única que recibe mercancía. */
    public boolean isReceivable() {
        return status == PurchaseStatus.REGISTERED && type == PurchaseType.PURCHASE;
    }

    /**
     * Actualiza el estado tras una recepción ya validada. Toca {@code updatedAt} para que Hibernate suba la versión
     * también entre dos recepciones parciales: una lectura previa queda desactualizada.
     *
     * @param complete no queda nada pendiente
     */
    public void applyReception(boolean complete) {
        if (!isReceivable() || receptionStatus == ReceptionStatus.COMPLETE) {
            throw new IllegalStateException("Solo una compra registrada con mercancía pendiente recibe recepciones");
        }
        receptionStatus = complete ? ReceptionStatus.COMPLETE : ReceptionStatus.PARTIAL;
        updatedAt = now();
    }

    /** PostgreSQL guarda microsegundos: truncar evita que la respuesta de una escritura difiera de la del GET. */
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
    public AssetCategory getAssetCategory() { return assetCategory; }
    public ExpenseCategory getExpenseCategory() { return expenseCategory; }
    public String getExpenseConcept() { return expenseConcept; }
    public BigDecimal getExpenseAmount() { return expenseAmount; }
    public BigDecimal getExpenseItbisRate() { return expenseItbisRate; }
    public CostType getCostType() { return costType; }
    public BigDecimal getServicesAmount() { return servicesAmount; }
    public BigDecimal getGoodsAmount() { return getNetAmount().subtract(servicesAmount); }
    /** Importe sin ITBIS, ya con el descuento. */
    public BigDecimal getNetAmount() { return subtotal.subtract(discount); }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getDiscount() { return discount; }
    public BigDecimal getItbis() { return itbis; }
    /** Nunca {@code null}. */
    public PurchaseTaxes getTaxes() { return taxes == null ? PurchaseTaxes.NONE : taxes; }
    public BigDecimal getTotal() { return total; }
    public BigDecimal getCredited() { return credited == null ? PurchaseCalculator.ZERO : credited; }
    public BigDecimal getDebited() { return debited == null ? PurchaseCalculator.ZERO : debited; }
    public BigDecimal getIsrWithheld() { return isrWithheld == null ? PurchaseCalculator.ZERO : isrWithheld; }
    public BigDecimal getItbisWithheld() { return itbisWithheld == null ? PurchaseCalculator.ZERO : itbisWithheld; }
    /** Vacía si no se retuvo nada; nunca {@code null}. */
    public Withholding getCashWithholding() { return cashWithholding == null ? new Withholding() : cashWithholding; }
    /** Total con sus notas de proveedor. */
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

    /** Sin NCF, notas ni importes: un log accidental no debe registrar datos fiscales. */
    @Override
    public String toString() {
        return "Purchase[id=" + id + ", companyId=" + companyId + ", status=" + status + "]";
    }
}
