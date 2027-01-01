package com.sanigest.billing.messaging.outbox;

import com.sanigest.billing.dtos.integration.InvoiceMailing;
import com.sanigest.billing.entity.ElectronicInvoice;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.contract.billing.event.InvoiceIssuedEvent;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.service.OutboxWriter;
import com.sanigest.validation.utils.text.Languages;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Records in the outbox, within the transaction that issues the invoice, the invoice's email to the customer
 * ({@link InvoiceIssuedEvent}). Notification Service sends it asynchronously: issuing does not depend on the email.
 */
@Component
public class InvoiceMailOutbox {

    private final OutboxWriter outbox;
    private final Clock clock;
    private final String topic;

    public InvoiceMailOutbox(OutboxWriter outbox, Clock clock,
            @Value("${billing.events.invoice-notifications-topic:" + InvoiceIssuedEvent.DEFAULT_TOPIC + "}") String topic) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = topic;
    }

    /**
     * Call it within the transaction in which {@code invoice} becomes issued, after the flush, or in which the DGII
     * accepts it.
     *
     * @param electronic its submission to the DGII; {@code null} if it is not electronic
     */
    public void appendIssued(Invoice invoice, InvoiceMailing mailing, ElectronicInvoice electronic) {
        if (invoice.getStatus() != InvoiceStatus.ISSUED) {
            throw new IllegalStateException("Only an issued invoice is sent by email");
        }
        var sender = mailing.sender();
        var data = new InvoiceIssuedEvent.Data(invoice.getId(), invoice.getCompanyId(), invoice.getNumber(),
            invoice.getNcf(), formatDate(invoice.getIssueDate()), formatDate(invoice.getDueDate()),
            InvoiceIssuedEvent.PaymentCondition.valueOf(invoice.getPaymentCondition().name()),
            formatAmount(invoice.getSubtotal()), formatAmount(invoice.getDiscount()), formatAmount(invoice.getItbis()),
            formatAmount(invoice.getTotal()), invoice.getCustomerName(), mailing.recipientEmail(), sender.companyName(),
            sender.email(), oneLine(sender.invoiceFooter()), sender.taxId(), electronic == null ? null
                : new InvoiceIssuedEvent.Electronic(electronic.getSecurityCode(), electronic.getQrUrl(),
                    electronic.getSignedAt(), electronic.isSimulated()),
            invoice.getTaxes().added().signum() == 0 ? null : formatAmount(invoice.getTaxes().added()),
            // A tax document speaks the language of the tax authority.
            invoice.getNcf() == null ? sender.language() : Languages.SPANISH);
        var event = InvoiceIssuedEvent.of(clock.instant(), data);
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            InvoiceIssuedEvent.AGGREGATE_TYPE, event.aggregateId(), topic, event.partitionKey(), event));
    }

    /** The footer may have line breaks; the email shows it on one line (without control characters). */
    private static String oneLine(String text) {
        if (text == null) {
            return null;
        }
        String line = text.replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        return line.isEmpty() ? null : line;
    }

    private static String formatDate(LocalDate date) {
        return date == null ? null : date.toString();
    }

    private static String formatAmount(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
