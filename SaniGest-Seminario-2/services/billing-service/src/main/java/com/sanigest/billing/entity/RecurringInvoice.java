package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.RecurringInvoiceCommand;
import com.sanigest.billing.enums.IncomeType;
import com.sanigest.billing.enums.RecurrenceFrequency;
import com.sanigest.billing.enums.RecurringInvoiceStatus;
import com.sanigest.billing.utils.SearchText;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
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

import org.springframework.data.domain.Persistable;

/**
 * Factura recurrente: lo que se le factura a un cliente cada cierto tiempo (iguala, alquiler, mensualidad). En cada fecha
 * crea un borrador con estos artículos y precios. Pertenece a un único {@code companyId}.
 */
@Entity
@Table(name = "recurring_invoices")
public class RecurringInvoice implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RecurringInvoiceStatus status;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "customer_name", nullable = false, length = 200)
    private String customerName;

    @Column(name = "customer_tax_id", length = 11)
    private String customerTaxId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RecurrenceFrequency frequency;

    /** Fecha del próximo borrador; en una terminada, la que ya pasa del fin. */
    @Column(name = "next_date", nullable = false)
    private LocalDate nextDate;

    /** Día acordado: {@code nextDate} puede ser anterior en un mes más corto. */
    @Column(name = "day_of_month", nullable = false)
    private int dayOfMonth;

    @Column(name = "end_date")
    private LocalDate endDate;

    /** Días para pagar; 0 si es de contado. */
    @Column(name = "credit_days", nullable = false)
    private int creditDays;

    @Column(length = 1000)
    private String notes;

    /** El de sus facturas; {@code null} en las anteriores a pedirlo: por operaciones. */
    @Enumerated(EnumType.STRING)
    @Column(name = "income_type", length = 20)
    private IncomeType incomeType;

    @ElementCollection
    @CollectionTable(name = "recurring_invoice_lines", joinColumns = @JoinColumn(name = "recurring_invoice_id"))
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

    @Column(name = "last_invoice_id")
    private UUID lastInvoiceId;

    @Column(name = "last_invoice_number", length = 20)
    private String lastInvoiceNumber;

    /** Cliente sin acentos ni mayúsculas ({@link SearchText}). */
    @Column(name = "search_text", nullable = false, columnDefinition = "text")
    private String searchText;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private UUID idempotencyKey;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected RecurringInvoice() {}

    /** @param products artículo del catálogo de cada producto de las líneas, ya comprobados */
    public static RecurringInvoice create(RecurringInvoiceCommand command, InvoiceCustomer customer,
            Map<UUID, CatalogItem> products, UUID idempotencyKey, UUID createdBy) {
        var recurring = new RecurringInvoice();
        recurring.id = UUID.randomUUID();
        recurring.companyId = command.companyId();
        recurring.status = RecurringInvoiceStatus.ACTIVE;
        recurring.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        recurring.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        recurring.assign(command, customer, products);
        return recurring;
    }

    /** Una terminada vuelve a estar activa: sus fechas ya se validaron. Una pausada sigue en pausa. */
    public void update(RecurringInvoiceCommand command, InvoiceCustomer customer, Map<UUID, CatalogItem> products) {
        assign(command, customer, products);
        if (status == RecurringInvoiceStatus.FINISHED) status = RecurringInvoiceStatus.ACTIVE;
    }

    private void assign(RecurringInvoiceCommand c, InvoiceCustomer customer, Map<UUID, CatalogItem> products) {
        customerId = Objects.requireNonNull(c.customerId(), "customerId");
        customerName = customer.name();
        customerTaxId = customer.taxId();
        frequency = Objects.requireNonNull(c.frequency(), "frequency");
        // Guardar sin tocar la fecha (28 de febrero de una del día 31) no cambia el día acordado.
        if (!c.nextDate().equals(nextDate)) {
            nextDate = c.nextDate();
            dayOfMonth = nextDate.getDayOfMonth();
        }
        endDate = c.endDate();
        creditDays = c.creditDays();
        notes = c.notes();
        incomeType = c.incomeType();

        var newLines = c.lines().stream().map(line -> InvoiceLine.of(line, products.get(line.productId()))).toList();
        // Reemplazar el contenido (no la lista) para que Hibernate siga la colección.
        lines.clear();
        lines.addAll(newLines);
        var amounts = InvoiceLine.sum(newLines);
        subtotal = amounts.subtotal();
        discount = amounts.discount();
        itbis = amounts.itbis();
        total = amounts.total();
        searchText = SearchText.join(Stream.of(customerName));
    }

    public void pause() {
        requireStatus(RecurringInvoiceStatus.ACTIVE);
        status = RecurringInvoiceStatus.PAUSED;
    }

    /** Las fechas que pasaron en pausa no se facturan. */
    public void resume(LocalDate today) {
        requireStatus(RecurringInvoiceStatus.PAUSED);
        status = RecurringInvoiceStatus.ACTIVE;
        while (nextDate.isBefore(today)) nextDate = frequency.next(nextDate, dayOfMonth);
        finishIfEnded();
    }

    /** Anota el borrador de {@code nextDate} y pasa a la fecha siguiente. */
    public void invoicedAs(Invoice invoice) {
        requireStatus(RecurringInvoiceStatus.ACTIVE);
        lastInvoiceId = invoice.getId();
        lastInvoiceNumber = invoice.getNumber();
        nextDate = frequency.next(nextDate, dayOfMonth);
        finishIfEnded();
    }

    private void finishIfEnded() {
        if (endDate != null && nextDate.isAfter(endDate)) status = RecurringInvoiceStatus.FINISHED;
    }

    public boolean isDueOn(LocalDate today) {
        return status == RecurringInvoiceStatus.ACTIVE && !nextDate.isAfter(today);
    }

    private void requireStatus(RecurringInvoiceStatus expected) {
        if (status != expected) throw new IllegalStateException("La factura recurrente está " + status);
    }

    /** El id viene asignado: sin esto Spring Data haría {@code merge} en el alta. */
    @Override
    public boolean isNew() {
        return createdAt == null;
    }

    /** PostgreSQL guarda microsegundos: truncar evita que la respuesta de una escritura difiera de la del GET. */
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    @PrePersist
    void onCreate() {
        createdAt = now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = now();
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public RecurringInvoiceStatus getStatus() { return status; }
    public UUID getCustomerId() { return customerId; }
    public String getCustomerName() { return customerName; }
    public String getCustomerTaxId() { return customerTaxId; }
    public RecurrenceFrequency getFrequency() { return frequency; }
    public LocalDate getNextDate() { return nextDate; }
    public LocalDate getEndDate() { return endDate; }
    public int getCreditDays() { return creditDays; }
    public String getNotes() { return notes; }
    public IncomeType getIncomeType() { return incomeType == null ? IncomeType.OPERATIONS : incomeType; }
    public List<InvoiceLine> getLines() { return Collections.unmodifiableList(lines); }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getDiscount() { return discount; }
    public BigDecimal getItbis() { return itbis; }
    public BigDecimal getTotal() { return total; }
    public UUID getLastInvoiceId() { return lastInvoiceId; }
    public String getLastInvoiceNumber() { return lastInvoiceNumber; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }

    @Override
    public String toString() {
        return "RecurringInvoice[id=" + id + ", companyId=" + companyId + ", status=" + status + "]";
    }
}
