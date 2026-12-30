package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Line already interpreted. A value that could not be interpreted arrives as {@code null} and its error is already recorded. */
public record InvoiceLineCommand(
    UUID productId,
    BigDecimal quantity,
    BigDecimal unitPrice,
    BigDecimal discountPercent,
    BigDecimal itbisRate,
    boolean itbisExempt
) {

    /**
     * The same lines with the price from {@code prices}: whoever invoices does not decide it (the discount is there to
     * lower it). A product that is not there keeps its line (it already has its error).
     */
    public static List<InvoiceLineCommand> withUnitPrices(List<InvoiceLineCommand> lines, Map<UUID, BigDecimal> prices) {
        return lines.stream()
            .map(l -> prices.containsKey(l.productId())
                ? new InvoiceLineCommand(l.productId(), l.quantity(), prices.get(l.productId()), l.discountPercent(),
                    l.itbisRate(), l.itbisExempt())
                : l)
            .toList();
    }
}
