package com.sanigest.billing.messaging.outbox;

import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.embeddable.CreditNoteLine;
import com.sanigest.billing.entity.embeddable.InvoiceLine;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.contract.billing.event.SaleCreditedEvent;
import com.sanigest.contract.billing.event.SaleRecordedEvent;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.service.OutboxWriter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Records in the outbox, within the transaction that issues the invoice, the sale for analytics and accounting
 * ({@link SaleRecordedEvent}). They consume it asynchronously: issuing does not depend on them.
 */
@Component
public class SaleRecordedOutbox {

    private final OutboxWriter outbox;
    private final Clock clock;
    private final String topic;

    public SaleRecordedOutbox(OutboxWriter outbox, Clock clock,
            @Value("${billing.events.sales-topic:" + SaleRecordedEvent.DEFAULT_TOPIC + "}") String topic) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = topic;
    }

    /** Call it within the transaction in which {@code invoice} becomes issued, after the flush. */
    public void appendIssued(Invoice invoice) {
        if (invoice.getStatus() != InvoiceStatus.ISSUED) {
            throw new IllegalStateException("Only an issued invoice is a sale");
        }
        var lines = invoice.getLines().stream().map(SaleRecordedOutbox::toLine).toList();
        var data = new SaleRecordedEvent.Data(invoice.getId(), invoice.getCompanyId(), invoice.getNumber(),
            formatDate(invoice.getIssueDate()), formatDate(invoice.getDueDate()),
            SaleRecordedEvent.PaymentCondition.valueOf(invoice.getPaymentCondition().name()),
            SaleRecordedEvent.ReceiptType.valueOf(invoice.getReceiptType().name()), invoice.getCustomerId(),
            invoice.getCreatedBy(), formatAmount(invoice.getSubtotal()), formatAmount(invoice.getDiscount()),
            formatAmount(invoice.getItbis()), formatAmount(invoice.getTotal()), lines,
            toMethod(invoice.getPaymentMethod()), invoice.getPaymentAccountId(),
            formatAmount(invoice.getTaxes().legalTip()), formatAmount(invoice.getTaxes().selectiveTax()),
            formatAmount(invoice.getTaxes().otherTaxes()));
        var event = SaleRecordedEvent.of(clock.instant(), data);
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            SaleRecordedEvent.AGGREGATE_TYPE, event.aggregateId(), topic, event.partitionKey(), event));
    }

    /**
     * What a credit note subtracts from the sale, through the same topic: it arrives after it.
     *
     * @param balanceReduced what the invoice's balance went down with it
     */
    public void appendCredit(CreditNote note, BigDecimal balanceReduced) {
        var lines = note.getLines().stream().map(SaleRecordedOutbox::toLine).toList();
        var event = SaleCreditedEvent.of(clock.instant(), new SaleCreditedEvent.Data(note.getId(), note.getInvoiceId(),
            note.getCompanyId(), note.getNumber(), formatDate(note.getIssueDate()), formatAmount(note.getSubtotal()),
            formatAmount(note.getDiscount()), formatAmount(note.getItbis()), formatAmount(note.getTotal()), lines,
            formatAmount(balanceReduced), formatAmount(note.getRefunded()), toMethod(note.getRefundMethod()),
            note.getRefundAccountId(), note.isRestocked(), note.isItbisExcluded(),
            formatAmount(note.getTaxes().legalTip()), formatAmount(note.getTaxes().selectiveTax()),
            formatAmount(note.getTaxes().otherTaxes())));
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            SaleRecordedEvent.AGGREGATE_TYPE, event.aggregateId(), topic, event.partitionKey(), event));
    }

    private static SaleCreditedEvent.Line toLine(CreditNoteLine line) {
        var credited = line.getCredited();
        return new SaleCreditedEvent.Line(line.getInvoiceLine() + 1, toPlainText(credited.ownUnitQuantity()),
            formatAmount(credited.getSubtotal()), formatAmount(credited.getDiscount()),
            formatAmount(credited.getItbis()),
            formatAmount(credited.getTotal()), SaleRecordedEvent.ItemType.valueOf(credited.getProductType().name()));
    }

    private static SaleRecordedEvent.Line toLine(InvoiceLine line) {
        return new SaleRecordedEvent.Line(line.getProductId(), line.getProductName(),
            SaleRecordedEvent.ItemType.valueOf(line.getProductType().name()), toPlainText(line.ownUnitQuantity()),
            toPlainText(ownUnitPrice(line)), formatAmount(line.getSubtotal()), formatAmount(line.getDiscount()),
            formatAmount(line.getItbis()), formatAmount(line.getTotal()), formatAmount(line.getItbisRate()),
            line.isItbisExempt(), line.getCategoryId(), line.getParentId(), line.getParentName());
    }

    /** The quantities of an item only add up in one unit. */
    private static BigDecimal ownUnitPrice(InvoiceLine line) {
        return line.getUnitPrice().divide(line.getUnitFactor(), 4, RoundingMode.HALF_UP);
    }

    private static SaleRecordedEvent.PaymentMethod toMethod(PaymentMethod method) {
        return method == null ? null : SaleRecordedEvent.PaymentMethod.valueOf(method.name());
    }

    private static String formatDate(LocalDate date) {
        return date == null ? null : date.toString();
    }

    private static String formatAmount(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String toPlainText(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
