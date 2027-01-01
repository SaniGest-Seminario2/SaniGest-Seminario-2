package com.sanigest.billing.entity;

import com.sanigest.billing.dtos.command.QuoteCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.entity.embeddable.InvoiceLine;
import com.sanigest.billing.enums.status.QuoteStatus;
import com.sanigest.billing.utils.text.SearchText;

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
 * Quote: prices offered to a customer until {@code validUntil}. It belongs to a single {@code companyId}. It is not a
 * fiscal document. Once converted into an invoice it is immutable and keeps which one.
 */
@Entity
@Table(name = "quotes")
public class Quote implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    /** Prefix from the settings when created plus the company's sequence number; it does not change. */
    @Column(nullable = false, updatable = false, length = 30)
    private String number;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private QuoteStatus status;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "customer_name", nullable = false, length = 200)
    private String customerName;

    @Column(name = "customer_tax_id", length = 11)
    private String customerTaxId;

    /** Day it was last saved: that of its prices. */
    @Column(name = "issue_date", nullable = false)
    private LocalDate issueDate;

    @Column(name = "valid_until", nullable = false)
    private LocalDate validUntil;

    @Column(length = 1000)
    private String notes;

    @ElementCollection
    @CollectionTable(name = "quote_lines", joinColumns = @JoinColumn(name = "quote_id"))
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

    @Column(name = "invoice_id")
    private UUID invoiceId;

    @Column(name = "invoice_number", length = 20)
    private String invoiceNumber;

    /** Number and customer without accents or uppercase ({@link SearchText}). */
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

    protected Quote() {}

    /** @param products catalog item of each product on the lines, already checked */
    public static Quote create(QuoteCommand command, String number, LocalDate today, InvoiceCustomer customer,
            Map<UUID, CatalogItem> products, UUID idempotencyKey, UUID createdBy) {
        var quote = new Quote();
        quote.id = UUID.randomUUID();
        quote.companyId = command.companyId();
        quote.number = Objects.requireNonNull(number, "number");
        quote.status = QuoteStatus.OPEN;
        quote.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        quote.createdBy = Objects.requireNonNull(createdBy, "createdBy");
        quote.assign(command, today, customer, products);
        return quote;
    }

    public void update(QuoteCommand command, LocalDate today, InvoiceCustomer customer, Map<UUID, CatalogItem> products) {
        requireStatus(QuoteStatus.OPEN);
        assign(command, today, customer, products);
    }

    private void assign(QuoteCommand command, LocalDate today, InvoiceCustomer customer,
        Map<UUID, CatalogItem> products) {
        customerId = Objects.requireNonNull(command.customerId(), "customerId");
        customerName = customer.name();
        customerTaxId = customer.taxId();
        issueDate = today;
        validUntil = Objects.requireNonNull(command.validUntil(), "validUntil");
        notes = command.notes();

        var newLines = command.lines().stream().map(line -> InvoiceLine.of(line, products.get(line.productId())))
            .toList();
        // Replace the content (not the list) so that Hibernate tracks the collection.
        lines.clear();
        lines.addAll(newLines);
        var amounts = InvoiceLine.sum(newLines);
        subtotal = amounts.subtotal();
        discount = amounts.discount();
        itbis = amounts.itbis();
        total = amounts.total();
        searchText = SearchText.join(Stream.of(number, customerName));
    }

    public void reject() {
        requireStatus(QuoteStatus.OPEN);
        status = QuoteStatus.REJECTED;
    }

    public void reopen() {
        requireStatus(QuoteStatus.REJECTED);
        status = QuoteStatus.OPEN;
    }

    public void invoicedAs(Invoice invoice) {
        requireStatus(QuoteStatus.OPEN);
        status = QuoteStatus.INVOICED;
        invoiceId = invoice.getId();
        invoiceNumber = invoice.getNumber();
    }

    private void requireStatus(QuoteStatus expected) {
        if (status != expected) throw new IllegalStateException("The quote is " + status);
    }

    /** The status the user sees: an open one whose validity ended is expired. */
    public QuoteStatus statusOn(LocalDate today) {
        return status == QuoteStatus.OPEN && validUntil.isBefore(today) ? QuoteStatus.EXPIRED : status;
    }

    /** The id comes assigned: without this Spring Data would do a {@code merge} on creation. */
    @Override
    public boolean isNew() {
        return createdAt == null;
    }

    /** PostgreSQL stores microseconds: truncating prevents a write's response from differing from the GET's. */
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
    public String getNumber() { return number; }
    /** The stored one: never {@code EXPIRED} ({@link #statusOn}). */
    public QuoteStatus getStatus() { return status; }
    public UUID getCustomerId() { return customerId; }
    public String getCustomerName() { return customerName; }
    public String getCustomerTaxId() { return customerTaxId; }
    public LocalDate getIssueDate() { return issueDate; }
    public LocalDate getValidUntil() { return validUntil; }
    public String getNotes() { return notes; }
    public List<InvoiceLine> getLines() { return Collections.unmodifiableList(lines); }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getDiscount() { return discount; }
    public BigDecimal getItbis() { return itbis; }
    public BigDecimal getTotal() { return total; }
    public UUID getInvoiceId() { return invoiceId; }
    public String getInvoiceNumber() { return invoiceNumber; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public long getVersion() { return version; }

    @Override
    public String toString() {
        return "Quote[id=" + id + ", companyId=" + companyId + ", status=" + status + "]";
    }
}
