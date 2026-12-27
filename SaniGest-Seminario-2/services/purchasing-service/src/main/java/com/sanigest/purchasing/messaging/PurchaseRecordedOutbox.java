package com.sanigest.purchasing.messaging;

import com.sanigest.contract.purchasing.event.PurchaseRecordedEvent;
import com.sanigest.contract.purchasing.event.SupplierNoteRecordedEvent;
import com.sanigest.outbox.OutboxMessage;
import com.sanigest.outbox.OutboxWriter;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseLine;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.enums.PurchaseStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Registra en el outbox, dentro de la transacción que registra el documento, la compra para analítica
 * ({@link PurchaseRecordedEvent}). A diferencia de {@link PurchaseStockOutbox}, cuenta todo documento registrado:
 * compras con cualquier recepción, gastos y activos.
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

    /** Llamar dentro de la transacción en la que {@code purchase} pasa a registrada, después del flush. */
    public void registered(Purchase purchase) {
        if (purchase.getStatus() != PurchaseStatus.REGISTERED) {
            throw new IllegalStateException("Solo se publica un documento registrado");
        }
        var lines = purchase.getLines().stream().map(PurchaseRecordedOutbox::line).toList();
        var data = new PurchaseRecordedEvent.Data(purchase.getId(), purchase.getCompanyId(), purchase.getNumber(),
            PurchaseRecordedEvent.Type.valueOf(purchase.getType().name()), date(purchase.getDocumentDate()),
            date(purchase.getDueDate()),
            PurchaseRecordedEvent.PaymentCondition.valueOf(purchase.getPaymentCondition().name()),
            purchase.getReceptionStatus() == null ? null
                : PurchaseRecordedEvent.ReceptionStatus.valueOf(purchase.getReceptionStatus().name()),
            purchase.getSupplierId(), name(purchase.getExpenseCategory()), name(purchase.getAssetCategory()),
            purchase.getCreatedBy(), amount(purchase.getSubtotal()), amount(purchase.getDiscount()),
            amount(purchase.getItbis()), amount(purchase.getTotal()), lines,
            amount(purchase.getTaxes().extraCost()));
        var event = PurchaseRecordedEvent.of(clock.instant(), data);
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            PurchaseRecordedEvent.AGGREGATE_TYPE, event.aggregateId(), topic, event.partitionKey(), event));
    }

    /** Llamar dentro de la transacción que registra {@code note}. */
    public void noted(SupplierNote note, Purchase purchase) {
        var event = SupplierNoteRecordedEvent.of(clock.instant(), new SupplierNoteRecordedEvent.Data(note.getId(),
            purchase.getId(), note.getCompanyId(), note.getNumber(),
            SupplierNoteRecordedEvent.Kind.valueOf(note.getKind().name()), date(note.getNoteDate()),
            PurchaseRecordedEvent.Type.valueOf(purchase.getType().name()), name(purchase.getExpenseCategory()),
            amount(note.getGoodsAmount().add(note.getServicesAmount())), amount(note.getItbis()),
            amount(note.getTotal()),
            amount(purchase.getTaxes().ofNote(note.getTaxes(), note.getItbis(), purchase.getItbis()).extraCost())));
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            event.aggregateType(), event.aggregateId(), topic, event.partitionKey(), event));
    }

    private static PurchaseRecordedEvent.Line line(PurchaseLine line) {
        return new PurchaseRecordedEvent.Line(line.getProductId(), line.getProductName(), line.getDescription(),
            line.getQuantity().stripTrailingZeros().toPlainString(), line.getUnitCost().stripTrailingZeros()
                .toPlainString(), amount(line.getSubtotal()), amount(line.getDiscount()), amount(line.getItbis()),
            amount(line.getTotal()));
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static String date(LocalDate date) {
        return date == null ? null : date.toString();
    }

    private static String amount(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
