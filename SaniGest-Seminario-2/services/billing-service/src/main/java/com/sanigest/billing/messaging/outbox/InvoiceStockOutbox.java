package com.sanigest.billing.messaging.outbox;

import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.embeddable.CreditNoteLine;
import com.sanigest.billing.entity.embeddable.InvoiceLine;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.ProductType;
import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.inventory.event.StockMovementEvent.Direction;
import com.sanigest.contract.inventory.event.StockMovementEvent.Line;
import com.sanigest.contract.inventory.event.StockMovementEvent.Source;
import com.sanigest.contract.inventory.event.StockMovementEvent.SourceType;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.service.OutboxWriter;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Records in the outbox, within the transaction that issues the invoice, the stock going out for its products.
 * Catalog Service applies it asynchronously: the invoice does not depend on Catalog being available.
 * <p>
 * Only lines of type {@link ProductType#PRODUCT} count; services have no stock. An invoice without products records
 * nothing. Catalog ignores the products that do not track inventory.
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

    /** Id of the invoice's stock reservation: that of its movement, which consumes it when applied. */
    public static UUID reservationId(UUID invoiceId) {
        return StockMovementEvent.eventIdFor(new Source(SourceType.SALES_INVOICE, invoiceId, null));
    }

    /**
     * Call it within the transaction in which {@code invoice} becomes issued, after the flush.
     *
     * @param allowNegative the company sells what it does not have
     */
    public void appendIssued(Invoice invoice, boolean allowNegative) {
        if (invoice.getStatus() != InvoiceStatus.ISSUED) {
            throw new IllegalStateException("Only an issued invoice moves stock");
        }
        List<Line> lines = invoice.getLines().stream()
            .filter(line -> line.getProductType() == ProductType.PRODUCT)
            .map(line -> toLine(line, invoice.getWarehouseId()))
            .toList();
        if (lines.isEmpty()) {
            return;
        }
        var event = StockMovementEvent.of(clock.instant(), invoice.getCompanyId(),
            new Source(SourceType.SALES_INVOICE, invoice.getId(), invoice.getNumber()), Direction.OUT, lines)
            .datedOn(invoice.getIssueDate()).soldTo(invoice.getCustomerId()).allowingNegative(allowNegative);
        append(event, invoice.getId());
    }

    /**
     * Products a credit note returns to stock. The document is the invoice, so the product's history links to it; the
     * event's id also comes from the note: each one produces its own movement.
     *
     * @param warehouseId the one of the invoice: the goods return to where they left from
     */
    public void appendReturn(CreditNote note, UUID warehouseId) {
        List<Line> lines = note.getLines().stream().map(CreditNoteLine::getCredited)
            .filter(line -> line.getProductType() == ProductType.PRODUCT)
            .map(line -> toLine(line, warehouseId))
            .toList();
        if (!note.isRestocked() || lines.isEmpty()) {
            return;
        }
        append(StockMovementEvent.ofPart(clock.instant(), note.getCompanyId(),
            new Source(SourceType.SALES_INVOICE, note.getInvoiceId(), note.getInvoiceNumber()), note.getId(),
            note.getNumber(), Direction.IN, lines).datedOn(note.getIssueDate()), note.getInvoiceId());
    }

    private static Line toLine(InvoiceLine line, UUID warehouseId) {
        var moved = new Line(line.getProductId(), line.ownUnitQuantity(), warehouseId);
        return line.getSerials().isEmpty() ? moved.ofLot(line.getLot(), null) : moved.ofSerials(line.getSerials());
    }

    private void append(StockMovementEvent event, UUID invoiceId) {
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(), AGGREGATE_TYPE,
            invoiceId.toString(), topic, event.partitionKey(), event));
    }
}
