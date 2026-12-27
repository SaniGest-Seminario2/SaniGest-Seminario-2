package com.sanigest.catalog.messaging;

import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.ProductType;
import com.sanigest.catalog.repository.StockHistory;
import com.sanigest.contract.inventory.event.ProductCostEvent;
import com.sanigest.outbox.OutboxMessage;
import com.sanigest.outbox.OutboxWriter;

import java.math.BigDecimal;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Registra en el outbox el costo de un producto, en la transacción que lo guarda. Los servicios no llevan costo de ventas. */
@Component
public class ProductCostOutbox {

    private final OutboxWriter outbox;
    private final StockHistory history;
    private final String topic;

    public ProductCostOutbox(OutboxWriter outbox, StockHistory history,
            @Value("${catalog.events.product-costs-topic:" + ProductCostEvent.DEFAULT_TOPIC + "}") String topic) {
        this.outbox = outbox;
        this.history = history;
        this.topic = topic;
    }

    /** Llamar después del flush: el evento se identifica por la versión del producto. */
    public void recorded(Product product) {
        if (product.getType() != ProductType.PRODUCT) return;
        var event = ProductCostEvent.of(product.getUpdatedAt(), product.getVersion(), new ProductCostEvent.Data(
            product.getId(), product.getCompanyId(), plain(history.opening(product.getCompanyId(), product.getId())),
            plain(product.getCost())));
        outbox.append(new OutboxMessage(event.eventId(), event.eventType(), event.eventVersion(),
            ProductCostEvent.AGGREGATE_TYPE, product.getId().toString(), topic, event.partitionKey(), event));
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
