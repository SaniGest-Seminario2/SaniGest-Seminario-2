package com.sanigest.billing.messaging;

import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.CreditNoteLine;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.ProductType;
import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.inventory.event.StockMovementEvent.Direction;
import com.sanigest.contract.inventory.event.StockMovementEvent.Line;
import com.sanigest.contract.inventory.event.StockMovementEvent.Source;
import com.sanigest.contract.inventory.event.StockMovementEvent.SourceType;
import com.sanigest.outbox.OutboxMessage;
import com.sanigest.outbox.OutboxWriter;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Registra en el outbox, dentro de la transacción que emite la factura, la salida de existencias de sus productos.
 * Catalog Service la aplica de forma asíncrona: la factura no depende de que Catalog esté disponible.
 * <p>
 * Solo cuentan las líneas de tipo {@link ProductType#PRODUCT}; los servicios no tienen existencias. Una factura sin
 * productos no registra nada. Catalog ignora los productos que no controlan inventario.
 */
@Component
public class InvoiceStockOutbox {

    static final String AGGREGATE_TYPE = "SALES_INVOICE";

    private final OutboxWriter outbox;
    private final Clock clock;
    private final String topic;

    public InvoiceStockOutbox(OutboxWriter outbox, Clock clock,
            @Value("${billing.events.stock-movements-topic:" + StockMovementEvent.DEFAULT_TOPIC + "}") String topic) {
        this.outbox = outbox;
        this.clock = clock;
        this.topic = topic;
    }

    /** Id de la reserva de existencias de la factura: el de su movimiento, que la consume al aplicarse. */
    public static UUID reservationId(UUID invoiceId) {
        return StockMovementEvent.eventIdFor(new Source(SourceType.SALES_INVOICE, invoiceId, null));
    }

    /** Llamar dentro de la transacción en la que {@code invoice} pasa a emitida, después del flush. */
    public void issued(Invoice invoice) {
        if (invoice.getStatus() != InvoiceStatus.ISSUED) {
            throw new IllegalStateException("Solo una factura emitida mueve existencias");
        }
        List<Line> lines = invoice.getLines().stream()
            .filter(line -> line.getProductType() == ProductType.PRODUCT)
            .map(line -> new Line(line.getProductId(), line.getQuantity()))
            .toList();
        if (lines.isEmpty()) {
            return;
        }
        var event = StockMovementEvent.of(clock.instant(), invoice.getCompanyId(),
            new Source(SourceType.SALES_INVOICE, invoice.getId(), invoice.getNumber()), Direction.OUT, lines);
        append(event, invoice.getId());
    }

    /**
     * Entrada de los productos que devuelve una nota de crédito. El documento es la factura, así el historial del producto
     * enlaza con ella; el id del evento sale además de la nota: cada una produce su propio movimiento.
     */
    public void returned(CreditNote note) {
        List<Line> lines = note.getLines().stream().map(CreditNoteLine::getCredited)
            .filter(line -> line.getProductType() == ProductType.PRODUCT)
            .map(line -> new Line(line.getProductId(), line.getQuantity()))
            .toList();
        if (!note.isRestocked() || lines.isEmpty()) {
            return;
        }
        append(StockMovementEvent.ofPart(clock.instant(), note.getCompanyId(),
            new Source(SourceType.SALES_INVOICE, note.getInvoiceId(), note.getInvoiceNumber()), note.getId(),
            Direction.IN, lines), note.getInvoiceId());
    }

    private void append(StockMovementEvent event, UUID invoiceId) {
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(), AGGREGATE_TYPE,
            invoiceId.toString(), topic, event.partitionKey(), event));
    }
}
