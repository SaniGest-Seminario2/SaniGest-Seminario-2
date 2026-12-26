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
 * Registra en el outbox, dentro de la transacción que registra la compra, la entrada de existencias de sus productos.
 * Catalog Service la aplica de forma asíncrona.
 * <p>
 * Solo mueve stock una compra ({@link PurchaseType#PURCHASE}) registrada con la mercancía recibida por completo
 * ({@link ReceptionStatus#COMPLETE}). Una recepción {@code PARTIAL} o {@code PENDING} no registra nada: el documento no
 * dice qué cantidades llegaron, y un registro es inmutable. Gastos y activos no tienen productos del catálogo.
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

    /** Llamar dentro de la transacción en la que {@code purchase} pasa a registrada, después del flush. */
    public void registered(Purchase purchase) {
        if (purchase.getStatus() != PurchaseStatus.REGISTERED) {
            throw new IllegalStateException("Solo una compra registrada mueve existencias");
        }
        if (purchase.getType() != PurchaseType.PURCHASE || purchase.getReceptionStatus() != ReceptionStatus.COMPLETE) {
            return;
        }
        List<Line> lines = purchase.getLines().stream()
            .filter(line -> line.getProductId() != null)
            .map(line -> new Line(line.getProductId(), line.getQuantity()))
            .toList();
        if (lines.isEmpty()) {
            return;
        }
        append(purchase, StockMovementEvent.of(clock.instant(), purchase.getCompanyId(), source(purchase), Direction.IN,
            lines));
    }

    /**
     * Entrada de lo recibido en una recepción posterior al registro. Llamar dentro de su transacción. El documento del
     * movimiento es la compra (es lo que muestra el historial del producto); el evento es propio de la recepción.
     */
    public void received(Purchase purchase, PurchaseReception reception) {
        List<Line> lines = reception.getLines().stream()
            .map(line -> new Line(line.getProductId(), line.getQuantity()))
            .toList();
        append(purchase, StockMovementEvent.ofPart(clock.instant(), purchase.getCompanyId(), source(purchase),
            reception.getId(), Direction.IN, lines));
    }

    /** Salida de lo que se devolvió al proveedor con {@code note}. Llamar dentro de su transacción. */
    public void returned(Purchase purchase, SupplierNote note) {
        List<Line> lines = note.getReturned().stream()
            .map(line -> new Line(line.getProductId(), line.getQuantity()))
            .toList();
        append(purchase, StockMovementEvent.ofPart(clock.instant(), purchase.getCompanyId(), source(purchase),
            note.getId(), Direction.OUT, lines));
    }

    private static Source source(Purchase purchase) {
        return new Source(SourceType.PURCHASE, purchase.getId(), purchase.getNumber());
    }

    private void append(Purchase purchase, StockMovementEvent event) {
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(), AGGREGATE_TYPE,
            purchase.getId().toString(), topic, event.partitionKey(), event));
    }
}
