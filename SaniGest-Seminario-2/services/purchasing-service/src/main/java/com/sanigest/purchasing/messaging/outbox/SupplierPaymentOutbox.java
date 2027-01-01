package com.sanigest.purchasing.messaging.outbox;

import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.service.OutboxWriter;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Records in the outbox, within the transaction that saves the payment or the cash purchase, the money out for "Ingresos y egresos"
 * ({@link SupplierPaymentRegisteredEvent}), without what was withheld: that money did not go out. Billing Service consumes it asynchronously: the payment
 * does not depend on it.
 */
@Component
public class SupplierPaymentOutbox {

    private final OutboxWriter outbox;
    private final Clock clock;
    private final String topic;

    public SupplierPaymentOutbox(OutboxWriter outbox, Clock clock,
            @Value("${purchasing.events.supplier-payments-topic:" + SupplierPaymentRegisteredEvent.DEFAULT_TOPIC + "}")
            String topic) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = topic;
    }

    /** Call within the transaction that records {@code payment}, after the flush. */
    public void appendPayment(SupplierPayment payment, Purchase purchase) {
        if (!payment.getPurchaseId().equals(purchase.getId())) {
            throw new IllegalArgumentException("The payment does not belong to that record");
        }
        append(new SupplierPaymentRegisteredEvent.Data(payment.getId(), payment.getCompanyId(),
            payment.getNumber(), purchase.getId(), purchase.getNumber(),
            PurchaseRecordedEvent.Type.valueOf(purchase.getType().name()), purchase.getConcept(),
            nameOf(purchase.getExpenseCategory()), nameOf(purchase.getAssetCategory()), purchase.getSupplierName(),
            payment.getPaymentDate().toString(), toMethod(payment.getMethod()), formatMoney(payment.getPaidOut()),
            payment.getReference(), payment.getNotes(), payment.getCreatedByName(), payment.getCreatedAt(),
            payment.getAccountId(), null, formatMoney(payment.getWithholding().getIsrAmount()),
            formatMoney(payment.getWithholding().getItbisAmount()), formatMoney(payment.getAmount())));
    }

    /** The same, for a cash document ({@link Purchase#isPaidInCash()}): its date is the document's. */
    public void paidInCash(Purchase purchase) {
        if (!purchase.isPaidInCash()) {
            throw new IllegalArgumentException("The record is not a cash one");
        }
        var withholding = purchase.getCashWithholding();
        // A purchase's notes accept more text than a payment's: they are read in the purchase.
        append(new SupplierPaymentRegisteredEvent.Data(purchase.getId(), purchase.getCompanyId(),
            purchase.getNumber(), purchase.getId(), purchase.getNumber(),
            PurchaseRecordedEvent.Type.valueOf(purchase.getType().name()), purchase.getConcept(),
            nameOf(purchase.getExpenseCategory()), nameOf(purchase.getAssetCategory()), purchase.getSupplierName(),
            purchase.getDocumentDate().toString(), toMethod(purchase.getPaymentMethod()),
            formatMoney(purchase.getTotal().subtract(withholding.getTotal())),
            purchase.getPaymentReference(), null, null, purchase.getCreatedAt(), purchase.getPaymentAccountId(), null,
            formatMoney(withholding.getIsrAmount()), formatMoney(withholding.getItbisAmount()),
            formatMoney(purchase.getTotal())));
    }

    /** Money a supplier note moved: nothing is withheld in it. Call within the transaction that records it. */
    public void appendSettlement(SupplierNote note, Purchase purchase) {
        append(new SupplierPaymentRegisteredEvent.Data(note.getId(), note.getCompanyId(), note.getNumber(),
            purchase.getId(), purchase.getNumber(), PurchaseRecordedEvent.Type.valueOf(purchase.getType().name()),
            purchase.getConcept(), nameOf(purchase.getExpenseCategory()), nameOf(purchase.getAssetCategory()),
            purchase.getSupplierName(), note.getNoteDate().toString(), toMethod(note.getPaymentMethod()),
            formatMoney(note.getSettled()), note.getPaymentReference(), note.getReason(), note.getCreatedByName(),
            note.getCreatedAt(), note.getPaymentAccountId(),
            SupplierPaymentRegisteredEvent.NoteKind.valueOf(note.getKind().name()), formatMoney(BigDecimal.ZERO),
            formatMoney(BigDecimal.ZERO), formatMoney(note.getSettled())));
    }

    private void append(SupplierPaymentRegisteredEvent.Data data) {
        var event = SupplierPaymentRegisteredEvent.of(clock.instant(), data);
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            event.aggregateType(), event.aggregateId(), topic, event.partitionKey(), event));
    }

    private static SupplierPaymentRegisteredEvent.Method toMethod(SupplierPaymentMethod value) {
        return value == null ? null : SupplierPaymentRegisteredEvent.Method.valueOf(value.name());
    }

    private static String formatMoney(BigDecimal value) {
        return value.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    private static String nameOf(Enum<?> value) {
        return value == null ? null : value.name();
    }
}
