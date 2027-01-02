package com.sanigest.billing.dtos.integration;

import com.sanigest.billing.dtos.command.InvoiceLineCommand;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * What an invoice takes of a product, in its own unit, adding up its lines.
 *
 * @param lots the part of {@code quantity} whose lines chose a lot, or a serial number, which is one of a single unit
 */
public record StockDemand(BigDecimal quantity, Map<String, BigDecimal> lots) {

    /** Of a line. */
    public static StockDemand of(InvoiceLineCommand line) {
        var quantity = line.ownUnitQuantity();
        if (!line.serials().isEmpty()) {
            return new StockDemand(quantity, line.serials().stream().collect(Collectors.toMap(serial -> serial, serial -> BigDecimal.ONE,
                (first, same) -> first, LinkedHashMap::new)));
        }
        return new StockDemand(quantity, line.lot() == null ? Map.of() : Map.of(line.lot(), quantity));
    }

    public StockDemand plus(StockDemand other) {
        var joined = new LinkedHashMap<>(lots);
        other.lots.forEach((lot, units) -> joined.merge(lot, units, BigDecimal::add));
        return new StockDemand(quantity.add(other.quantity), joined);
    }
}
