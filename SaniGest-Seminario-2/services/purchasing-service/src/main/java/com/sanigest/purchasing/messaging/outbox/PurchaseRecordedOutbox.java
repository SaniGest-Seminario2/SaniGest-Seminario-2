package com.sanigest.purchasing.messaging.outbox;

import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierNoteRecordedEvent;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.service.OutboxWriter;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.entity.embeddable.PurchaseLine;
import com.sanigest.purchasing.enums.status.PurchaseStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Records in the outbox, within the transaction that registers the document, the purchase for analytics and
 * accounting ({@link PurchaseRecordedEvent}). Unlike {@link PurchaseStockOutbox}, it counts every registered document:
 * purchases with any reception status, expenses and assets.
 */
@Component
public class PurchaseRecordedOutbox {

    private final OutboxWriter outbox;
    private final Clock clock;
    private final String topic;

    public PurchaseRecordedOutbox(OutboxWriter outbox, Clock clock,
            @Value("${purchasing.events.purchases-topic:" + PurchaseRecordedEvent.DEFAULT_TOPIC + "}") String topic) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = topic;
    }

    /** Call within the transaction in which {@code purchase} becomes registered, after the flush. */
    public void appendRegistered(Purchase purchase) {
        if (purchase.getStatus() != PurchaseStatus.REGISTERED) {
            throw new IllegalStateException("Only a registered document is published");
        }
        var lines = purchase.getLines().stream().map(PurchaseRecordedOutbox::toLine).toList();
        var taxes = purchase.getTaxes();
        var data = new PurchaseRecordedEvent.Data(purchase.getId(), purchase.getCompanyId(), purchase.getNumber(),
            PurchaseRecordedEvent.Type.valueOf(purchase.getType().name()), formatDate(purchase.getDocumentDate()),
            formatDate(purchase.getDueDate()),
            PurchaseRecordedEvent.PaymentCondition.valueOf(purchase.getPaymentCondition().name()),
            purchase.getReceptionStatus() == null ? null
                : PurchaseRecordedEvent.ReceptionStatus.valueOf(purchase.getReceptionStatus().name()),
            purchase.getSupplierId(), nameOf(purchase.getExpenseCategory()), nameOf(purchase.getAssetCategory()),
            purchase.getCreatedBy(), formatAmount(purchase.getSubtotal()), formatAmount(purchase.getDiscount()),
            formatAmount(purchase.getItbis()), formatAmount(purchase.getTotal()), lines,
            formatAmount(taxes.extraCost()), formatAmount(purchase.getItbis().subtract(taxes.itbisToCost())),
            formatAmount(taxes.itbisProportional()), formatAmount(taxes.itbisToCost()), formatAmount(taxes.selectiveTax()),
            formatAmount(taxes.otherTaxes()), formatAmount(taxes.legalTip()));
        var event = PurchaseRecordedEvent.of(clock.instant(), data);
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            PurchaseRecordedEvent.AGGREGATE_TYPE, event.aggregateId(), topic, event.partitionKey(), event));
    }

    /**
     * Call within the transaction that records {@code note}.
     *
     * @param itbisLeft ITBIS of the purchase left before the note
     */
    public void appendNote(SupplierNote note, Purchase purchase, BigDecimal itbisLeft) {
        var taxes = purchase.getTaxes().ofNote(note.getKind(), note.getTaxes(), itbisLeft, note.getItbis(),
            purchase.getItbis());
        var event = SupplierNoteRecordedEvent.of(clock.instant(), new SupplierNoteRecordedEvent.Data(note.getId(),
            purchase.getId(), note.getCompanyId(), note.getNumber(),
            SupplierNoteRecordedEvent.Kind.valueOf(note.getKind().name()), formatDate(note.getNoteDate()),
            PurchaseRecordedEvent.Type.valueOf(purchase.getType().name()), nameOf(purchase.getExpenseCategory()),
            formatAmount(note.getGoodsAmount().add(note.getServicesAmount())), formatAmount(note.getItbis()),
            formatAmount(note.getTotal()), formatAmount(taxes.extraCost()),
            formatAmount(note.getItbis().subtract(taxes.itbisToCost())), !note.getReturned().isEmpty(),
            nameOf(purchase.getAssetCategory())));
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            event.aggregateType(), event.aggregateId(), topic, event.partitionKey(), event));
    }

    private static PurchaseRecordedEvent.Line toLine(PurchaseLine line) {
        return new PurchaseRecordedEvent.Line(line.getProductId(), line.getProductName(), line.getDescription(),
            line.ownUnitQuantity().stripTrailingZeros().toPlainString(), ownUnitCost(line).stripTrailingZeros()
                .toPlainString(), formatAmount(line.getSubtotal()), formatAmount(line.getDiscount()),
                formatAmount(line.getItbis()),
            formatAmount(line.getTotal()), line.getCategoryId());
    }

    /** The quantities of a product only add up in one unit. */
    private static BigDecimal ownUnitCost(PurchaseLine line) {
        return line.getUnitCost().divide(line.getUnitFactor(), 4, RoundingMode.HALF_UP);
    }

    private static String nameOf(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static String formatDate(LocalDate date) {
        return date == null ? null : date.toString();
    }

    private static String formatAmount(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
