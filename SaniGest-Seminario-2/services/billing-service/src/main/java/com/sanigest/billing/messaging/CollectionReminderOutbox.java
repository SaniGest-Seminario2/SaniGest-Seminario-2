package com.sanigest.billing.messaging;

import com.sanigest.billing.dtos.InvoiceMailing;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.contract.billing.event.CollectionReminderEvent;
import com.sanigest.outbox.OutboxMessage;
import com.sanigest.outbox.OutboxWriter;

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
    public void reminded(UUID invoiceId, List<Invoice> documents, BigDecimal total, InvoiceMailing mailing, LocalDate today) {
        var sender = mailing.sender();
        var first = documents.getFirst();
        var event = CollectionReminderEvent.of(clock.instant(), new CollectionReminderEvent.Data(invoiceId,
            first.getCompanyId(), today.toString(), first.getCustomerName(), mailing.recipientEmail(), sender.companyName(),
            sender.email(), sender.taxId(), documents.stream().map(CollectionReminderOutbox::document).toList(), amount(total),
            sender.language()));
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            CollectionReminderEvent.AGGREGATE_TYPE, event.aggregateId(), topic, event.partitionKey(), event));
    }

    /** An opening balance's number is free text from an Excel file: without control characters. */
    private static CollectionReminderEvent.Document document(Invoice invoice) {
        return new CollectionReminderEvent.Document(invoice.getNumber().replaceAll("[\\s\\p{Cntrl}]+", " ").strip(),
            invoice.getDueDate().toString(), amount(invoice.getBalance()));
    }

    private static String amount(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
