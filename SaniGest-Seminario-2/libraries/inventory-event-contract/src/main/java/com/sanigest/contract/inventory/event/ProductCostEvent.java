package com.sanigest.contract.inventory.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Cost and initial stock of a product, when it is registered and each time the cost in its record changes. Catalog Service
 * publishes it so that Analytics Service knows the cost of what the company already had when it started using the system.
 *
 * <p>It is published to {@value #DEFAULT_TOPIC} with {@code companyId} as the partition key.
 */
public record ProductCostEvent(UUID eventId, String eventType, int eventVersion, Instant occurredAt, Data data)
        implements DomainEvent {

    public static final String EVENT_TYPE = "catalog.product.cost";
    public static final int EVENT_VERSION = 1;
    public static final String DEFAULT_TOPIC = "catalog.product-costs.v1";
    public static final String AGGREGATE_TYPE = "PRODUCT_COST";

    /**
     * @param openingStock stock it was registered with; {@code "0"} if it had none or does not track
     * inventory
     * @param unitCost     the one in the record, without ITBIS; {@code "0"} if unknown
     */
    public record Data(UUID productId, long companyId, String openingStock, String unitCost) {
        public Data {
            Objects.requireNonNull(productId, "productId");
            Objects.requireNonNull(openingStock, "openingStock");
            Objects.requireNonNull(unitCost, "unitCost");
            if (companyId <= 0) throw new IllegalArgumentException("companyId debe ser positivo");
        }
    }

    public ProductCostEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(data, "data");
    }

    /** @param version the product's: the same change always produces the same {@code eventId} */
    public static ProductCostEvent of(Instant occurredAt, long version, Data data) {
        var name = EVENT_TYPE + ":" + data.productId() + ":" + version;
        return new ProductCostEvent(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)), EVENT_TYPE,
            EVENT_VERSION, occurredAt, data);
    }

    /** Partition key: a company's costs in order. */
    public String partitionKey() {
        return Long.toString(data.companyId());
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    /** Without the cost. */
    @Override
    public String toString() {
        return "ProductCostEvent[eventId=" + eventId + ", productId=" + data.productId() + "]";
    }
}
