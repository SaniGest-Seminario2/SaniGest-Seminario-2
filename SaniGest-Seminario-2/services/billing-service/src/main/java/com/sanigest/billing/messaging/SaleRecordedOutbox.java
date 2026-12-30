package com.sanigest.billing.messaging;

import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.CreditNoteLine;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.InvoiceLine;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.contract.billing.event.SaleCreditedEvent;
import com.sanigest.contract.billing.event.SaleRecordedEvent;
import com.sanigest.outbox.OutboxMessage;
import com.sanigest.outbox.OutboxWriter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Records in the outbox, within the transaction that issues the invoice, the sale for analytics
 * ({@link SaleRecordedEvent}). Analytics Service consumes it asynchronously: issuing does not depend on it.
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
    public void issued(Invoice invoice) {
        if (invoice.getStatus() != InvoiceStatus.ISSUED) {
            throw new IllegalStateException("Solo una factura emitida es una venta");
        }
        var lines = invoice.getLines().stream().map(SaleRecordedOutbox::line).toList();
        var data = new SaleRecordedEvent.Data(invoice.getId(), invoice.getCompanyId(), invoice.getNumber(),
            date(invoice.getIssueDate()), date(invoice.getDueDate()),
            SaleRecordedEvent.PaymentCondition.valueOf(invoice.getPaymentCondition().name()),
            SaleRecordedEvent.ReceiptType.valueOf(invoice.getReceiptType().name()), invoice.getCustomerId(),
            invoice.getCreatedBy(), amount(invoice.getSubtotal()), amount(invoice.getDiscount()),
            amount(invoice.getItbis()), amount(invoice.getTotal()), lines);
        var event = SaleRecordedEvent.of(clock.instant(), data);
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            SaleRecordedEvent.AGGREGATE_TYPE, event.aggregateId(), topic, event.partitionKey(), event));
    }

    /** What a credit note subtracts from the sale, through the same topic: it arrives after it. */
    public void credited(CreditNote note) {
        var lines = note.getLines().stream().map(SaleRecordedOutbox::line).toList();
        var event = SaleCreditedEvent.of(clock.instant(), new SaleCreditedEvent.Data(note.getId(), note.getInvoiceId(),
            note.getCompanyId(), note.getNumber(), date(note.getIssueDate()), amount(note.getSubtotal()),
            amount(note.getDiscount()), amount(note.getItbis()), amount(note.getTotal()), lines));
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            SaleRecordedEvent.AGGREGATE_TYPE, event.aggregateId(), topic, event.partitionKey(), event));
    }

    private static SaleCreditedEvent.Line line(CreditNoteLine line) {
        var credited = line.getCredited();
        return new SaleCreditedEvent.Line(line.getInvoiceLine() + 1, decimal(credited.getQuantity()),
            amount(credited.getSubtotal()), amount(credited.getDiscount()), amount(credited.getItbis()),
            amount(credited.getTotal()));
    }

    private static SaleRecordedEvent.Line line(InvoiceLine line) {
        return new SaleRecordedEvent.Line(line.getProductId(), line.getProductName(),
            SaleRecordedEvent.ItemType.valueOf(line.getProductType().name()), decimal(line.getQuantity()),
            decimal(line.getUnitPrice()), amount(line.getSubtotal()), amount(line.getDiscount()),
            amount(line.getItbis()), amount(line.getTotal()));
    }

    private static String date(LocalDate date) {
        return date == null ? null : date.toString();
    }

    private static String amount(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String decimal(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
