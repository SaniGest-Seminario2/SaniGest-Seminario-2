package com.sanigest.contract.inventory.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Movimiento de existencias causado por un documento de otro servicio: una factura emitida (salida) o una compra
 * con la mercancía recibida, al registrarla o en recepciones posteriores (entrada). Catalog Service lo aplica a {@code current_stock} de los productos
 * que controlan inventario.
 *
 * <p>Se publica en {@value #DEFAULT_TOPIC} con {@code companyId} como clave de partición. El {@code eventId} se deriva
 * del documento ({@link #eventIdFor}) o, si se recibe por partes, de cada recepción ({@link #ofPart}): cada uno produce
 * como máximo un movimiento, y el consumidor deduplica por
 * {@code eventId}, de modo que una reentrega (at-least-once) nunca mueve el stock dos veces.
 *
 * <p>Solo lleva identificadores y cantidades: ni precios, ni clientes, ni proveedores.
 */
public record StockMovementEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    long companyId,
    Source source,
    Direction direction,
    List<Line> lines
) implements DomainEvent {

    public static final String EVENT_TYPE = "inventory.stock.movement";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;
    public static final String DEFAULT_TOPIC = "inventory.stock-movements.v1";
    /** Escala máxima de una cantidad (la de {@code products.current_stock}). */
    public static final int MAX_SCALE = 4;

    /** {@code IN} suma existencias; {@code OUT} las resta. */
    public enum Direction { IN, OUT }

    /** Documento que causa el movimiento. */
    public enum SourceType { SALES_INVOICE, PURCHASE }

    /** @param documentNumber número visible del documento, solo para trazabilidad */
    public record Source(SourceType type, UUID documentId, String documentNumber) {
        public Source {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(documentId, "documentId");
        }
    }

    /** @param quantity positiva; el sentido lo da {@link Direction} */
    public record Line(UUID productId, BigDecimal quantity) {
        public Line {
            Objects.requireNonNull(productId, "productId");
            Objects.requireNonNull(quantity, "quantity");
            if (quantity.signum() <= 0) {
                throw new IllegalArgumentException("quantity debe ser positiva");
            }
            if (quantity.stripTrailingZeros().scale() > MAX_SCALE) {
                throw new IllegalArgumentException("quantity admite como máximo " + MAX_SCALE + " decimales");
            }
        }
    }

    public StockMovementEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(direction, "direction");
        if (companyId <= 0) {
            throw new IllegalArgumentException("companyId debe ser positivo");
        }
        lines = List.copyOf(Objects.requireNonNull(lines, "lines"));
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("lines no puede estar vacío");
        }
        if (lines.stream().map(Line::productId).distinct().count() != lines.size()) {
            throw new IllegalArgumentException("lines no puede repetir un producto");
        }
    }

    /**
     * Crea el evento agrupando las líneas por producto (una factura puede repetir un producto en varias líneas).
     * El {@code eventId} es {@link #eventIdFor}{@code (source)}.
     */
    public static StockMovementEvent of(Instant occurredAt, long companyId, Source source, Direction direction,
            List<Line> lines) {
        return create(eventIdFor(source), occurredAt, companyId, source, direction, lines);
    }

    /**
     * Movimiento de una parte del documento (una recepción de la compra): {@code source} sigue siendo el documento, para
     * la trazabilidad, y el {@code eventId} se deriva además de {@code partId}.
     */
    public static StockMovementEvent ofPart(Instant occurredAt, long companyId, Source source, UUID partId,
            Direction direction, List<Line> lines) {
        return create(uuid(nameOf(source) + ":" + Objects.requireNonNull(partId, "partId")), occurredAt, companyId, source,
            direction, lines);
    }

    private static StockMovementEvent create(UUID eventId, Instant occurredAt, long companyId, Source source,
            Direction direction, List<Line> lines) {
        Map<UUID, BigDecimal> totals = new LinkedHashMap<>();
        for (Line line : lines) {
            totals.merge(line.productId(), line.quantity(), BigDecimal::add);
        }
        List<Line> grouped = totals.entrySet().stream().map(e -> new Line(e.getKey(), e.getValue())).toList();
        return new StockMovementEvent(eventId, EVENT_TYPE, EVENT_VERSION, occurredAt, companyId, source,
            direction, grouped);
    }

    /** Identificador estable del movimiento de un documento: el mismo documento siempre produce el mismo id. */
    public static UUID eventIdFor(Source source) {
        return uuid(nameOf(source));
    }

    private static String nameOf(Source source) {
        return LOGICAL_NAME + ":" + source.type() + ":" + source.documentId();
    }

    private static UUID uuid(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }

    /** Clave de partición: todos los movimientos de una empresa en orden. */
    public String partitionKey() {
        return Long.toString(companyId);
    }

    @Override
    public String id() {
        return eventId.toString();
    }
}
