package com.sanigest.catalog.inventory.messaging.outbox;

import com.sanigest.catalog.inventory.dtos.view.PostedMovement;
import com.sanigest.catalog.inventory.repository.StockLevelRepository;
import com.sanigest.contract.inventory.event.StockValuedEvent;
import com.sanigest.contract.inventory.event.StockValuedEvent.Line;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.service.OutboxWriter;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Records in the outbox what a document did to the value of the stock, in the transaction that moves the units. */
@Component
public class StockValueOutbox {

    private final OutboxWriter outbox;
    private final StockLevelRepository levels;
    private final String topic;

    public StockValueOutbox(OutboxWriter outbox, StockLevelRepository levels,
            @Value("${catalog.events.valued-movements-topic:" + StockValuedEvent.DEFAULT_TOPIC + "}") String topic) {
        this.outbox = outbox;
        this.levels = levels;
        this.topic = topic;
    }

    /** @param posted all the movements of one document. Those that moved nothing are left out; without any other, there is no event */
    public void appendValuation(List<PostedMovement> posted) {
        var valued = posted.stream().filter(StockValueOutbox::changesValue).toList();
        if (valued.isEmpty()) return;
        var entry = posted.getFirst().entry();
        var categories = levels.findCategories(entry.companyId(),
            valued.stream().map(movement -> movement.entry().productId()).collect(Collectors.toSet()));
        var lines = valued.stream().map(movement -> toLine(movement, categories.get(movement.entry().productId()))).toList();
        var document = entry.document();
        var event = StockValuedEvent.of(entry.occurredAt(), new StockValuedEvent.Data(entry.companyId(),
            StockValuedEvent.Kind.valueOf(entry.kind().name()), document.id(), document.number(), document.partId(),
            document.partNumber(), entry.documentDate(), lines));
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            StockValuedEvent.AGGREGATE_TYPE, event.id(), topic, event.partitionKey(), event));
    }

    private static boolean changesValue(PostedMovement movement) {
        var change = movement.change();
        return movement.entry().quantity().signum() != 0 || change.value().signum() != 0 || change.difference().signum() != 0;
    }

    private static Line toLine(PostedMovement movement, UUID categoryId) {
        var entry = movement.entry();
        var change = movement.change();
        return new Line(movement.id(), entry.productId(), entry.warehouseId(), entry.quantity(), change.unitCost(),
            change.value(), change.difference(), categoryId);
    }
}
