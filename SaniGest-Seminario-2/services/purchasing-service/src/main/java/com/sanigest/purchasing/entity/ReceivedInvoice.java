package com.sanigest.purchasing.entity;

import com.sanigest.purchasing.dtos.command.AdditionalTax;
import com.sanigest.purchasing.dtos.integration.IncomingInvoice;
import com.sanigest.purchasing.entity.embeddable.AddedTaxes;
import com.sanigest.purchasing.entity.embeddable.ReceivedInvoiceLine;
import com.sanigest.purchasing.enums.status.ReceivedInvoiceStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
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
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Electronic invoice a supplier issued to the company. The document does not change; the company's response does, only
 * once, and it is communicated to the issuer and to the DGII in the background. It creates no debt or stock: that is done
 * by the purchase registered with its e-NCF.
 */
@Entity
@Table(name = "received_invoices")
public class ReceivedInvoice {

    public static final int MAX_REASON = 250;

    @Id
    private UUID id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private long companyId;

    @Column(name = "issuer_tax_id", nullable = false, updatable = false, length = 11)
    private String issuerTaxId;

    @Column(name = "issuer_name", nullable = false, updatable = false, length = 200)
    private String issuerName;

    @Column(nullable = false, updatable = false, length = 13)
    private String ncf;

    @Column(name = "issue_date", nullable = false, updatable = false)
    private LocalDate issueDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_condition", nullable = false, updatable = false, length = 20)
    private PaymentCondition paymentCondition;

    @Column(name = "due_date", updatable = false)
    private LocalDate dueDate;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal subtotal;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal discount;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal itbis;

    /** {@code null}: an invoice from before they were read. */
    @Embedded
    private AddedTaxes taxes;

    @Column(nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal total;

    @ElementCollection
    @CollectionTable(name = "received_invoice_lines", joinColumns = @JoinColumn(name = "received_invoice_id"))
    @OrderColumn(name = "line_index")
    private List<ReceivedInvoiceLine> lines = new ArrayList<>();

    @Column(name = "search_text", nullable = false, updatable = false, length = 300)
    private String searchText;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReceivedInvoiceStatus status;

    /** Only when rejecting. */
    @Column(length = MAX_REASON)
    private String reason;

    @Column(name = "responded_by")
    private UUID respondedBy;

    @Column(name = "responded_by_name", length = 200)
    private String respondedByName;

    @Column(name = "responded_at")
    private Instant respondedAt;

    /** When the response was communicated; {@code null} if there is none yet or it could not be sent. */
    @Column(name = "response_sent_at")
    private Instant responseSentAt;

    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    @Version
    private Long version;

    protected ReceivedInvoice() {}

    public ReceivedInvoice(long companyId, IncomingInvoice document, Instant now) {
        id = UUID.randomUUID();
        this.companyId = companyId;
        issuerTaxId = document.issuerTaxId();
        issuerName = document.issuerName();
        ncf = document.ncf();
        issueDate = document.issueDate();
        paymentCondition = document.paymentCondition();
        dueDate = document.dueDate();
        subtotal = document.amounts().subtotal();
        discount = document.amounts().discount();
        itbis = document.amounts().itbis();
        taxes = AdditionalTax.classify(document.additionalTaxes());
        total = document.amounts().total();
        lines.addAll(document.lines());
        searchText = SearchText.join(Stream.of(issuerName, issuerTaxId, ncf));
        receivedAt = now;
        status = ReceivedInvoiceStatus.PENDING;
    }

    /** @param rejection reason for the rejection; {@code null} if it is approved */
    public void respond(String rejection, UUID actorId, String actorName, Instant now) {
        if (status != ReceivedInvoiceStatus.PENDING) throw new IllegalStateException("Already answered");
        status = rejection == null ? ReceivedInvoiceStatus.APPROVED : ReceivedInvoiceStatus.REJECTED;
        reason = rejection;
        respondedBy = actorId;
        respondedByName = actorName;
        respondedAt = now;
        nextAttemptAt = now;
    }

    /** The next sending attempt: after a failure, or in case the process dies while sending. */
    public void retryAt(Instant at) {
        nextAttemptAt = at;
    }

    public void responseSent(Instant now) {
        responseSentAt = now;
        nextAttemptAt = null;
    }

    public UUID getId() { return id; }
    public long getCompanyId() { return companyId; }
    public String getIssuerTaxId() { return issuerTaxId; }
    public String getIssuerName() { return issuerName; }
    public String getNcf() { return ncf; }
    public LocalDate getIssueDate() { return issueDate; }
    public PaymentCondition getPaymentCondition() { return paymentCondition; }
    public LocalDate getDueDate() { return dueDate; }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getDiscount() { return discount; }
    public BigDecimal getItbis() { return itbis; }
    public AddedTaxes getTaxes() { return taxes == null ? AddedTaxes.NONE : taxes; }
    public BigDecimal getTotal() { return total; }
    public List<ReceivedInvoiceLine> getLines() { return Collections.unmodifiableList(lines); }
    public Instant getReceivedAt() { return receivedAt; }
    public ReceivedInvoiceStatus getStatus() { return status; }
    public String getReason() { return reason; }
    public String getRespondedByName() { return respondedByName; }
    public Instant getRespondedAt() { return respondedAt; }
    public Instant getResponseSentAt() { return responseSentAt; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }

    /** No fiscal data. */
    @Override
    public String toString() {
        return "ReceivedInvoice[id=" + id + ", companyId=" + companyId + ", status=" + status + "]";
    }
}
