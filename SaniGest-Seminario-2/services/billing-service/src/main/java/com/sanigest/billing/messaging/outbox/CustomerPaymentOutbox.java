package com.sanigest.billing.messaging.outbox;

import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.Payment;
import com.sanigest.contract.billing.event.CustomerPaymentRegisteredEvent;
import com.sanigest.contract.billing.event.SaleRecordedEvent;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.service.OutboxWriter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Records in the outbox, within the transaction that saves the collection, the money the customer paid and what they withheld
 * ({@link CustomerPaymentRegisteredEvent}), for accounting. Every collection goes through here: the one of a receivable and the
 * one of the cash register.
 */
@Component
public class CustomerPaymentOutbox {

    private final OutboxWriter outbox;
    private final Clock clock;
    private final String topic;

    public CustomerPaymentOutbox(OutboxWriter outbox, Clock clock,
            @Value("${billing.events.customer-payments-topic:" + CustomerPaymentRegisteredEvent.DEFAULT_TOPIC + "}")
            String topic) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = topic;
    }

    /** Call it within the transaction that records {@code payment}. */
    public void appendPayment(Payment payment, Invoice invoice) {
        if (!payment.getInvoiceId().equals(invoice.getId())) {
            throw new IllegalArgumentException("The collection does not belong to that invoice");
        }
        var event = CustomerPaymentRegisteredEvent.of(clock.instant(), new CustomerPaymentRegisteredEvent.Data(
            payment.getId(), payment.getCompanyId(), payment.getNumber(), invoice.getId(), invoice.getNumber(),
            invoice.getCustomerId(), payment.getPaymentDate().toString(), formatAmount(payment.getAmount()),
            formatAmount(payment.getIsrWithheld()), formatAmount(payment.getItbisWithheld()),
            formatAmount(payment.getReceived()), payment.getMethod() == null ? null
                : SaleRecordedEvent.PaymentMethod.valueOf(payment.getMethod().name()),
            payment.getAccountId(), payment.getCreatedBy()));
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            event.aggregateType(), event.aggregateId(), topic, event.partitionKey(), event));
    }

    private static String formatAmount(BigDecimal value) {
        return value.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }
}
