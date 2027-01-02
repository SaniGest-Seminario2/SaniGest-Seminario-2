package com.sanigest.catalog.messaging.outbox;

import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.type.ProductType;
import com.sanigest.catalog.inventory.Inventory;
import com.sanigest.contract.inventory.event.ProductCostEvent;
import com.sanigest.outbox.dtos.OutboxMessage;
import com.sanigest.outbox.service.OutboxWriter;

import java.math.BigDecimal;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Records a product's cost in the outbox, in the transaction that saves it. Services carry no cost of sales. */
@Component
public class ProductCostOutbox {

    private final OutboxWriter outbox;
    private final Inventory inventory;
    private final String topic;

    public ProductCostOutbox(OutboxWriter outbox, Inventory inventory,
            @Value("${catalog.events.product-costs-topic:" + ProductCostEvent.DEFAULT_TOPIC + "}") String topic) {
        this.outbox = outbox;
        this.inventory = inventory;
        this.topic = topic;
    }

    /** Call it after the flush: the event is identified by the product's version. */
    public void appendCost(Product product) {
        if (product.getType() != ProductType.PRODUCT) return;
        var event = ProductCostEvent.of(product.getUpdatedAt(), product.getVersion(), new ProductCostEvent.Data(
            product.getId(), product.getCompanyId(),
            toPlainText(inventory.openingStock(product.getCompanyId(), product.getId())),
            toPlainText(product.getCost())));
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            ProductCostEvent.AGGREGATE_TYPE, product.getId().toString(), topic, event.partitionKey(), event));
    }

    private static String toPlainText(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
