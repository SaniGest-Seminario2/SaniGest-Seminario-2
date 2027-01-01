package com.sanigest.purchasing.messaging.outbox;

import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.inventory.event.StockMovementEvent.Direction;
import com.sanigest.contract.inventory.event.StockMovementEvent.Line;
import com.sanigest.contract.inventory.event.StockMovementEvent.Lot;
import com.sanigest.contract.inventory.event.StockMovementEvent.Source;
import com.sanigest.contract.inventory.event.StockMovementEvent.SourceType;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.service.OutboxWriter;
import com.sanigest.purchasing.dtos.view.PurchaseReceptions;
import com.sanigest.purchasing.dtos.view.ReceptionProduct;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseReception;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.entity.embeddable.PurchaseReceptionLine;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.ReceptionStatus;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.utils.calculator.PurchaseCosts;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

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
    public void appendRegistered(Purchase purchase) {
        if (purchase.getStatus() != PurchaseStatus.REGISTERED) {
            throw new IllegalStateException("Only a registered purchase moves stock");
        }
        if (purchase.getType() != PurchaseType.PURCHASE || purchase.getReceptionStatus() != ReceptionStatus.COMPLETE) {
            return;
        }
        Map<UUID, BigDecimal> costs = PurchaseCosts.byProduct(purchase);
        List<Line> lines = PurchaseReceptions.of(purchase, List.of()).products().stream()
            .map(receptionProduct -> new Line(receptionProduct.productId(), receptionProduct.ordered(),
                purchase.getWarehouseId(), costs.get(receptionProduct.productId())))
            .toList();
        append(purchase, StockMovementEvent.of(clock.instant(), purchase.getCompanyId(), toSource(purchase),
            Direction.IN,
            lines).datedOn(purchase.getDocumentDate()));
    }

    /**
     * Stock coming in from a receipt of goods after registration. Call within its transaction. The movement's document
     * is the purchase (it is what the product's history shows); the event belongs to the receipt.
     *
     * @param before what each product had received
     */
    public void appendReception(Purchase purchase, PurchaseReception reception, List<ReceptionProduct> before) {
        Map<UUID, BigDecimal> costs = PurchaseCosts.byProduct(purchase);
        Map<UUID, ReceptionProduct> products = before.stream()
            .collect(Collectors.toMap(ReceptionProduct::productId, Function.identity()));
        // The lots of a product cost what all that arrived of it does.
        Map<UUID, List<PurchaseReceptionLine>> arrived = reception.getLines().stream()
            .collect(Collectors.groupingBy(PurchaseReceptionLine::getProductId, LinkedHashMap::new, Collectors.toList()));
        List<Line> lines = arrived.entrySet().stream().map(product -> {
            BigDecimal quantity = product.getValue().stream().map(PurchaseReceptionLine::getQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
            var lots = product.getValue().stream().filter(line -> line.getLot() != null)
                .map(line -> new Lot(line.getLot(), line.getExpiresOn(), line.getQuantity())).toList();
            var serials = product.getValue().stream().flatMap(line -> line.getSerials().stream()).toList();
            var moved = new Line(product.getKey(), quantity, reception.getWarehouseId(),
                receivedCost(products.get(product.getKey()), costs, quantity), lots);
            return serials.isEmpty() ? moved : moved.ofSerials(serials);
        }).toList();
        append(purchase, StockMovementEvent.ofPart(clock.instant(), purchase.getCompanyId(), toSource(purchase),
            reception.getId(), reception.getNumber(), Direction.IN, lines).datedOn(reception.getReceptionDate()));
    }

    private static BigDecimal receivedCost(ReceptionProduct product, Map<UUID, BigDecimal> costs, BigDecimal quantity) {
        return PurchaseCosts.receivedCost(costs.get(product.productId()), product.ordered(), product.received(),
            quantity);
    }

    /** Stock going out for what was returned to the supplier with {@code note}. Call within its transaction. */
    public void appendReturn(Purchase purchase, SupplierNote note, boolean allowNegative) {
        List<Line> lines = note.getReturned().stream()
            .map(line -> new Line(line.getProductId(), line.getQuantity(), note.getWarehouseId()).ofSerials(line.getSerials()))
            .toList();
        append(purchase, StockMovementEvent.ofPart(clock.instant(), purchase.getCompanyId(), toSource(purchase),
            note.getId(), note.getNumber(), Direction.OUT, lines).datedOn(note.getNoteDate())
            .allowingNegative(allowNegative));
    }

    private static Source toSource(Purchase purchase) {
        return new Source(SourceType.PURCHASE, purchase.getId(), purchase.getNumber());
    }

    private void append(Purchase purchase, StockMovementEvent event) {
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(), AGGREGATE_TYPE,
            purchase.getId().toString(), topic, event.partitionKey(), event));
    }
}
