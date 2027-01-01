package com.sanigest.billing.messaging.outbox;

import com.sanigest.billing.dtos.integration.InvoiceMailing;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.contract.billing.event.CollectionReminderEvent;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.service.OutboxWriter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Records in the outbox, within the transaction, the email of a payment reminder ({@link CollectionReminderEvent}). */
@Component
public class CollectionReminderOutbox {

    private final OutboxWriter outbox;
    private final Clock clock;
    private final String topic;

    public CollectionReminderOutbox(OutboxWriter outbox, Clock clock,
            @Value("${billing.events.collection-reminders-topic:" + CollectionReminderEvent.DEFAULT_TOPIC + "}") String topic) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = topic;
    }

    /** @param invoiceId the receivable it is sent from, included in {@code documents} */
    public void appendReminder(UUID invoiceId, List<Invoice> documents, BigDecimal total, InvoiceMailing mailing,
        LocalDate today) {
        var sender = mailing.sender();
        var first = documents.getFirst();
        var event = CollectionReminderEvent.of(clock.instant(), new CollectionReminderEvent.Data(invoiceId,
            first.getCompanyId(), today.toString(), first.getCustomerName(), mailing.recipientEmail(), sender.companyName(),
            sender.email(), sender.taxId(), documents.stream().map(CollectionReminderOutbox::toDocument).toList(),
            formatAmount(total),
            sender.language()));
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            CollectionReminderEvent.AGGREGATE_TYPE, event.aggregateId(), topic, event.partitionKey(), event));
    }

    /** An opening balance's number is free text from an Excel file: without control characters. */
    private static CollectionReminderEvent.Document toDocument(Invoice invoice) {
        return new CollectionReminderEvent.Document(invoice.getNumber().replaceAll("[\\s\\p{Cntrl}]+", " ").strip(),
            invoice.getDueDate().toString(), formatAmount(invoice.getBalance()));
    }

    private static String formatAmount(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
