package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.InvoiceCommand;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.InvoiceIssuer;
import com.sanigest.billing.dtos.OpeningReceivable;
import com.sanigest.billing.enums.IncomeType;
import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.PaymentCondition;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.billing.enums.PaymentStatus;
import com.sanigest.billing.policy.InvoiceCalculator;
import com.sanigest.billing.utils.SearchText;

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
 * Factura de venta de una empresa. Pertenece siempre a un único {@code companyId}: toda consulta debe filtrar por él.
 * Un borrador ({@code DRAFT}) se edita; una emitida ({@code ISSUED}) es inmutable y tiene NCF.
 * <p>
 * Los importes los calcula {@link InvoiceCalculator} al asignar los valores, y el total les suma {@link SaleTaxes}. El nombre y el documento del cliente, y el
 * nombre y tipo de cada producto, se guardan al escribir. {@code searchText} es derivado para el listado.
 * {@code paymentStatus} y {@code balance} los mueven los cobros ({@link #applyPayment}) y las notas de crédito
 * ({@link #applyCredit}).
 */
@Entity
@Table(name = "invoices")
public class Invoice implements Persistable<UUID>, FiscalDocument {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    /** Correlativo por empresa ({@code FAC-000123}); se asigna en el alta (también a borradores) y no cambia. */
    @Column(nullable = false, updatable = false, length = 20)
    private String number;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private InvoiceStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "receipt_type", nullable = false, length = 30)
    private InvoiceReceiptType receiptType;

    /** Se asigna al emitir ({@code B01}/{@code B02} + 8 dígitos; electrónica, {@code E31}/{@code E32} + 10); {@code null} en borradores. */
    @Column(length = 13)
    private String ncf;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "customer_name", nullable = false, length = 200)
    private String customerName;

    @Column(name = "customer_tax_id", length = 11)
    private String customerTaxId;

    /** Nombre y RNC de la empresa al emitir; {@code null} en borradores y en las emitidas antes de guardarlos. */
    @Column(name = "issuer_name", length = 255)
    private String issuerName;

    @Column(name = "issuer_tax_id", length = 11)
    private String issuerTaxId;

    /** Como el nombre; {@code null} también en las anteriores a guardarlos. */
    @Embedded
    private IssuerDetails issuerDetails;

    /** Vencimiento de la secuencia del NCF, que la factura impresa debe mostrar; {@code null} si no vence. */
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

    /** Cómo se cobró de contado; {@code null} a crédito y en las emitidas antes de pedirlo. */
    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", length = 20)
    private PaymentMethod paymentMethod;

    /** Cuenta de dinero que recibió la venta de contado; {@code null} como {@code paymentMethod}. */
    @Column(name = "payment_account_id")
    private UUID paymentAccountId;

    @Column(name = "payment_reference", length = 50)
    private String paymentReference;

    /** Turno de caja que recibió el efectivo de una venta de contado; {@code null} si no entró en ninguno. */
    @Column(name = "cash_session_id")
    private UUID cashSessionId;

    /** Cotización de la que salió; {@code null} si se facturó directamente. */
    @Column(name = "quote_id")
    private UUID quoteId;

    @Column(name = "quote_number", length = 30)
    private String quoteNumber;

    /** Factura recurrente que creó el borrador; {@code null} en las demás. */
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

    /** Sumados en {@code total}. */
    @Embedded
    private SaleTaxes taxes;

    /** {@code null} en las anteriores a pedirlo: por operaciones. */
    @Enumerated(EnumType.STRING)
    @Column(name = "income_type", length = 20)
    private IncomeType incomeType;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal balance;

    /** Suma de sus notas de crédito; {@code null} si no tiene. */
    @Column(precision = 18, scale = 2)
    private BigDecimal credited;

    /** Suma de lo que retuvo el cliente en sus cobros; {@code null} si no retuvo. */
    @Column(name = "isr_withheld", precision = 18, scale = 2)
    private BigDecimal isrWithheld;

    @Column(name = "itbis_withheld", precision = 18, scale = 2)
    private BigDecimal itbisWithheld;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", length = 20)
    private PaymentStatus paymentStatus;

    /** Número, NCF y cliente sin acentos ni mayúsculas ({@link SearchText}). */
    @Column(name = "search_text", nullable = false, columnDefinition = "text")
    private String searchText;

    /** Clave del alta; única por empresa (índice parcial en db/invoices.sql). */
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
     * El id viene asignado, así que sin esto Spring Data haría {@code merge} y un alta repetida podría sobrescribir la
     * factura existente. Con esto siempre es un INSERT y la clave primaria la rechaza.
     */
    @Override
    public boolean isNew() {
        return createdAt == null;
    }

    /**
     * Crea un borrador o una factura emitida a partir de un comando ya validado por {@code InvoicePolicy}.
     *
     * @param ncf      NCF asignado si se emite; {@code null} para un borrador
     * @param products artículo del catálogo de cada producto de las líneas, ya comprobados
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
     * Reemplaza todo lo editable de un borrador (también para emitirlo). La empresa, el número, el autor y la fecha de
     * alta no cambian. Hibernate sube la versión solo si algún valor es distinto.
     */
    public void update(InvoiceCommand values, String ncf, InvoiceCustomer customer, Map<UUID, CatalogItem> products) {
        if (values.companyId() != companyId) {
            throw new IllegalArgumentException("Una factura no puede cambiar de empresa");
        }
        if (status != InvoiceStatus.DRAFT) {
            throw new IllegalStateException("Una factura emitida es inmutable");
        }
        assign(values, ncf, customer, products);
    }

    /**
     * Lo que un cliente ya debía ({@link InvoiceStatus#OPENING_BALANCE}), ya validado por {@code OpeningReceivablePolicy}.
     * {@code number} es el que tenía la factura; {@code receiptType} no significa nada: la columna es obligatoria.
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

    private void assign(InvoiceCommand c, String ncf, InvoiceCustomer customer, Map<UUID, CatalogItem> products) {
        status = Objects.requireNonNull(c.status(), "status");
        if ((status == InvoiceStatus.ISSUED) != (ncf != null)) {
            throw new IllegalArgumentException("Solo una factura emitida tiene NCF");
        }
        this.ncf = ncf;
        receiptType = Objects.requireNonNull(c.receiptType(), "receiptType");
        customerId = Objects.requireNonNull(c.customerId(), "customerId");
        customerName = Objects.requireNonNull(customer, "customer").name();
        customerTaxId = customer.taxId();
        paymentCondition = Objects.requireNonNull(c.paymentCondition(), "paymentCondition");
        issueDate = Objects.requireNonNull(c.issueDate(), "issueDate");
        dueDate = c.dueDate();
        notes = c.notes();
        paymentMethod = c.cashPayment().method();
        paymentAccountId = c.cashPayment().accountId();
        paymentReference = c.cashPayment().reference();

        var newLines = c.lines().stream().map(line -> InvoiceLine.of(line, products.get(line.productId()))).toList();
        // Reemplazar el contenido (no la lista) para que Hibernate siga la colección.
        lines.clear();
        lines.addAll(newLines);

        var amounts = InvoiceLine.sum(newLines);
        subtotal = amounts.subtotal();
        discount = amounts.discount();
        itbis = amounts.itbis();
        taxes = c.taxes();
        incomeType = c.incomeType();
        total = amounts.total().add(taxes.added());

        // Saldo inicial; lo mueven los cobros (applyPayment). Un borrador no genera cuenta por cobrar.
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

    /** Fija la cotización de la que sale: sus precios se respetan al editarla y emitirla. */
    public void fromQuote(Quote quote) {
        quoteId = quote.getId();
        quoteNumber = quote.getNumber();
    }

    /** Fija la factura recurrente que la creó: sus precios se respetan al editarla y emitirla. */
    public void fromRecurring(RecurringInvoice recurring) {
        recurringInvoiceId = recurring.getId();
    }

    /** Fija quién la emite. Llamar en la transacción que la emite, antes de guardarla. */
    public void issuedBy(InvoiceIssuer issuer) {
        if (status != InvoiceStatus.ISSUED) {
            throw new IllegalStateException("Un borrador no tiene emisor");
        }
        issuerName = issuer.name();
        issuerTaxId = issuer.taxId();
        issuerDetails = issuer.details();
    }

    public void ncfExpiresOn(LocalDate date) {
        ncfExpiresOn = date;
    }

    /**
     * Otro e-NCF para una factura electrónica que la DGII rechazó, con los datos actuales del cliente (la causa habitual del
     * rechazo). Es lo único que cambia en una emitida: la rechazada nunca tuvo validez fiscal.
     */
    public void replaceRejectedNcf(String ncf, InvoiceCustomer customer) {
        if (status != InvoiceStatus.ISSUED || !customer.id().equals(customerId)) {
            throw new IllegalStateException("Solo se reenvía una factura emitida, al mismo cliente");
        }
        this.ncf = Objects.requireNonNull(ncf, "ncf");
        customerName = customer.name();
        customerTaxId = customer.taxId();
        searchText = SearchText.join(Stream.of(number, ncf, customerName));
    }

    /**
     * Cuenta por cobrar: factura emitida a crédito o saldo inicial. Las de contado nacen pagadas y los borradores no
     * generan cuenta.
     */
    public boolean isReceivable() {
        return isOpeningBalance() || status == InvoiceStatus.ISSUED && paymentCondition == PaymentCondition.CREDIT;
    }

    public boolean isOpeningBalance() {
        return status == InvoiceStatus.OPENING_BALANCE;
    }

    /**
     * Baja el saldo con un cobro ya validado ({@code 0 < amount <= balance}) y actualiza el estado de pago: PARTIAL si
     * queda saldo, PAID si llega a cero. Hibernate sube la versión: una lectura previa queda desactualizada.
     */
    public void applyPayment(BigDecimal amount) {
        if (!isReceivable()) {
            throw new IllegalStateException("Solo una factura emitida a crédito recibe cobros");
        }
        if (amount == null || amount.signum() <= 0 || amount.compareTo(balance) > 0) {
            throw new IllegalArgumentException("El cobro debe ser mayor que 0 y no superar el saldo");
        }
        balance = InvoiceCalculator.round2(balance.subtract(amount));
        paymentStatus = balance.signum() == 0 ? PaymentStatus.PAID : PaymentStatus.PARTIAL;
    }

    /** Un cobro con lo que retuvo el cliente, que salda la factura aunque ese dinero no entre. */
    public void applyPayment(Payment payment) {
        applyPayment(payment.getAmount());
        isrWithheld = getIsrWithheld().add(payment.getIsrWithheld());
        itbisWithheld = getItbisWithheld().add(payment.getItbisWithheld());
    }

    /**
     * Aplica una nota de crédito: primero baja el saldo pendiente; lo que lo supera ya estaba cobrado.
     *
     * @return lo que hay que devolver al cliente
     */
    public BigDecimal applyCredit(BigDecimal amount) {
        if (status != InvoiceStatus.ISSUED) {
            throw new IllegalStateException("Solo una factura emitida admite notas de crédito");
        }
        if (amount == null || amount.signum() <= 0 || amount.compareTo(getNetTotal()) > 0) {
            throw new IllegalArgumentException("La nota debe ser mayor que 0 y no superar lo facturado");
        }
        BigDecimal received = getCollected().subtract(getIsrWithheld()).subtract(getItbisWithheld())
            .max(InvoiceCalculator.ZERO);
        BigDecimal applied = amount.min(balance);
        credited = InvoiceCalculator.round2(getCredited().add(amount));
        balance = InvoiceCalculator.round2(balance.subtract(applied));
        paymentStatus = balance.signum() == 0 ? PaymentStatus.PAID
            : balance.compareTo(getNetTotal()) == 0 ? PaymentStatus.PENDING : PaymentStatus.PARTIAL;
        // Lo que retuvo el cliente nunca entró: no se le devuelve.
        return InvoiceCalculator.round2(amount.subtract(applied).min(received));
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
    /** Importe sin ITBIS, propina ni otros impuestos. */
    public BigDecimal getNet() { return subtotal.subtract(discount); }
    public BigDecimal getTotal() { return total; }
    public BigDecimal getBalance() { return balance; }
    public UUID getCashSessionId() { return cashSessionId; }
    public BigDecimal getCredited() { return credited == null ? InvoiceCalculator.ZERO : credited; }
    public BigDecimal getIsrWithheld() { return isrWithheld == null ? InvoiceCalculator.ZERO : isrWithheld; }
    public BigDecimal getItbisWithheld() { return itbisWithheld == null ? InvoiceCalculator.ZERO : itbisWithheld; }
    /** Total menos sus notas de crédito. */
    public BigDecimal getNetTotal() { return total.subtract(getCredited()); }
    /** Lo cobrado que se conserva: sin lo devuelto por notas de crédito. */
    public BigDecimal getCollected() {
        return status == InvoiceStatus.DRAFT ? InvoiceCalculator.ZERO : getNetTotal().subtract(balance);
    }
    public PaymentStatus getPaymentStatus() { return paymentStatus; }
    public UUID getIdempotencyKey() { return idempotencyKey; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }

    /** Sin NCF, cliente, notas ni importes: un log accidental no debe registrar datos fiscales. */
    @Override
    public String toString() {
        return "Invoice[id=" + id + ", companyId=" + companyId + ", status=" + status + "]";
    }
}
