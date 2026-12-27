package com.sanigest.contract.inventory.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Costo y existencia inicial de un producto, al registrarlo y cada vez que cambia el costo de su ficha. Lo publica Catalog
 * Service para que Analytics Service conozca el costo de lo que la empresa ya tenía al empezar a usar el sistema.
 *
 * <p>Se publica en {@value #DEFAULT_TOPIC} con {@code companyId} como clave de partición.
 */
public record ProductCostEvent(UUID eventId, String eventType, int eventVersion, Instant occurredAt, Data data)
        implements DomainEvent {

    public static final String EVENT_TYPE = "catalog.product.cost";
    public static final int EVENT_VERSION = 1;
    public static final String DEFAULT_TOPIC = "catalog.product-costs.v1";
    public static final String AGGREGATE_TYPE = "PRODUCT_COST";

    /**
     * @param openingStock existencia con que se registró; {@code "0"} si no tenía o no controla inventario
     * @param unitCost     el de la ficha, sin ITBIS; {@code "0"} si no se conoce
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

    /** @param version la del producto: el mismo cambio siempre produce el mismo {@code eventId} */
    public static ProductCostEvent of(Instant occurredAt, long version, Data data) {
        var name = EVENT_TYPE + ":" + data.productId() + ":" + version;
        return new ProductCostEvent(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)), EVENT_TYPE,
            EVENT_VERSION, occurredAt, data);
    }

    /** Clave de partición: los costos de una empresa en orden. */
    public String partitionKey() {
        return Long.toString(data.companyId());
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    /** Sin el costo. */
    @Override
    public String toString() {
        return "ProductCostEvent[eventId=" + eventId + ", productId=" + data.productId() + "]";
    }
}
