package com.sanigest.billing.messaging;

import com.sanigest.billing.dtos.InvoiceMailing;
import com.sanigest.billing.entity.ElectronicInvoice;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.contract.billing.event.InvoiceIssuedEvent;
import com.sanigest.outbox.OutboxMessage;
import com.sanigest.outbox.OutboxWriter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Registra en el outbox, dentro de la transacción que emite la factura, el correo de la factura al cliente
 * ({@link InvoiceIssuedEvent}). Notification Service lo envía de forma asíncrona: la emisión no depende del correo.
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
     * Llamar dentro de la transacción en la que {@code invoice} pasa a emitida, después del flush, o en la que la DGII la
     * acepta.
     *
     * @param electronic su envío a la DGII; {@code null} si no es electrónica
     */
    public void issued(Invoice invoice, InvoiceMailing mailing, ElectronicInvoice electronic) {
        if (invoice.getStatus() != InvoiceStatus.ISSUED) {
            throw new IllegalStateException("Solo se envía por correo una factura emitida");
        }
        var sender = mailing.sender();
        var data = new InvoiceIssuedEvent.Data(invoice.getId(), invoice.getCompanyId(), invoice.getNumber(),
            invoice.getNcf(), date(invoice.getIssueDate()), date(invoice.getDueDate()),
            InvoiceIssuedEvent.PaymentCondition.valueOf(invoice.getPaymentCondition().name()),
            amount(invoice.getSubtotal()), amount(invoice.getDiscount()), amount(invoice.getItbis()),
            amount(invoice.getTotal()), invoice.getCustomerName(), mailing.recipientEmail(), sender.companyName(),
            sender.email(), oneLine(sender.invoiceFooter()), sender.taxId(), electronic == null ? null
                : new InvoiceIssuedEvent.Electronic(electronic.getSecurityCode(), electronic.getQrUrl(),
                    electronic.getSignedAt(), electronic.isSimulated()),
            invoice.getTaxes().added().signum() == 0 ? null : amount(invoice.getTaxes().added()));
        var event = InvoiceIssuedEvent.of(clock.instant(), data);
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            InvoiceIssuedEvent.AGGREGATE_TYPE, event.aggregateId(), topic, event.partitionKey(), event));
    }

    /** El pie puede tener saltos de línea; el correo lo muestra en una línea (sin caracteres de control). */
    private static String oneLine(String text) {
        if (text == null) {
            return null;
        }
        String line = text.replaceAll("[\\s\\p{Cntrl}]+", " ").strip();
        return line.isEmpty() ? null : line;
    }

    private static String date(LocalDate date) {
        return date == null ? null : date.toString();
    }

    private static String amount(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
