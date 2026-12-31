package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What an invoice takes of a product, adding up its lines.
 *
 * @param lots the part of {@code quantity} whose lines chose a lot
 */
public record StockDemand(BigDecimal quantity, Map<String, BigDecimal> lots) {

    /** Of a line. */
    public static StockDemand of(InvoiceLineCommand line) {
        return new StockDemand(line.quantity(), line.lot() == null ? Map.of() : Map.of(line.lot(), line.quantity()));
    }

    public StockDemand plus(StockDemand other) {
        var joined = new LinkedHashMap<>(lots);
        other.lots.forEach((lot, units) -> joined.merge(lot, units, BigDecimal::add));
        return new StockDemand(quantity.add(other.quantity), joined);
    }
}
