package com.sanigest.purchasing.messaging;

import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.inventory.event.StockMovementEvent.Direction;
import com.sanigest.contract.inventory.event.StockMovementEvent.Line;
import com.sanigest.contract.inventory.event.StockMovementEvent.Source;
import com.sanigest.contract.inventory.event.StockMovementEvent.SourceType;
import com.sanigest.outbox.OutboxMessage;
import com.sanigest.outbox.OutboxWriter;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseReception;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.enums.ReceptionStatus;

import java.time.Clock;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Records in the outbox, within the transaction that registers the purchase, its products' stock coming in.
 * Catalog Service applies it asynchronously.
 * <p>
 * Only a purchase ({@link PurchaseType#PURCHASE}) registered with the goods fully received
 * ({@link ReceptionStatus#COMPLETE}) moves stock. A {@code PARTIAL} or {@code PENDING} reception records nothing: the
 * document does not say which quantities arrived, and a registered document is immutable. Expenses and assets have no
 * catalog products.
 */
@Component
public class PurchaseStockOutbox {

    static final String AGGREGATE_TYPE = "PURCHASE";

    private final OutboxWriter outbox;
    private final Clock clock;
    private final String topic;

    public PurchaseStockOutbox(OutboxWriter outbox, Clock clock,
            @Value("${purchasing.events.stock-movements-topic:" + StockMovementEvent.DEFAULT_TOPIC + "}") String topic) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = topic;
    }

    /** Call within the transaction in which {@code purchase} becomes registered, after the flush. */
    public void registered(Purchase purchase) {
        if (purchase.getStatus() != PurchaseStatus.REGISTERED) {
            throw new IllegalStateException("Only a registered purchase moves stock");
        }
        if (purchase.getType() != PurchaseType.PURCHASE || purchase.getReceptionStatus() != ReceptionStatus.COMPLETE) {
            return;
        }
        List<Line> lines = purchase.getLines().stream()
            .filter(line -> line.getProductId() != null)
            .map(line -> new Line(line.getProductId(), line.getQuantity(), purchase.getWarehouseId()))
            .toList();
        if (lines.isEmpty()) {
            return;
        }
        append(purchase, StockMovementEvent.of(clock.instant(), purchase.getCompanyId(), source(purchase), Direction.IN,
            lines));
    }

    /**
     * Stock coming in from a receipt of goods after registration. Call within its transaction. The movement's document
     * is the purchase (it is what the product's history shows); the event belongs to the receipt.
     */
    public void received(Purchase purchase, PurchaseReception reception) {
        List<Line> lines = reception.getLines().stream()
            .map(line -> new Line(line.getProductId(), line.getQuantity(), reception.getWarehouseId()))
            .toList();
        append(purchase, StockMovementEvent.ofPart(clock.instant(), purchase.getCompanyId(), source(purchase),
            reception.getId(), Direction.IN, lines));
    }

    /** Stock going out for what was returned to the supplier with {@code note}. Call within its transaction. */
    public void returned(Purchase purchase, SupplierNote note, boolean allowNegative) {
        List<Line> lines = note.getReturned().stream()
            .map(line -> new Line(line.getProductId(), line.getQuantity(), note.getWarehouseId()))
            .toList();
        append(purchase, StockMovementEvent.ofPart(clock.instant(), purchase.getCompanyId(), source(purchase),
            note.getId(), Direction.OUT, lines).allowingNegative(allowNegative));
    }

    private static Source source(Purchase purchase) {
        return new Source(SourceType.PURCHASE, purchase.getId(), purchase.getNumber());
    }

    private void append(Purchase purchase, StockMovementEvent event) {
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(), AGGREGATE_TYPE,
            purchase.getId().toString(), topic, event.partitionKey(), event));
    }
}
