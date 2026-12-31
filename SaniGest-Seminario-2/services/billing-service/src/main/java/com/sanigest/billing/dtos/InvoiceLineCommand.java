package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Line already interpreted. A value that could not be interpreted arrives as {@code null} and its error is already recorded.
 *
 * @param lot the one all of the quantity leaves from, only in an invoice; {@code null}: what expires first
 */
public record InvoiceLineCommand(
    UUID productId,
    BigDecimal quantity,
    BigDecimal unitPrice,
    BigDecimal discountPercent,
    BigDecimal itbisRate,
    boolean itbisExempt,
    String lot
) {

    public static final int MAX_LOT = 60;

    public InvoiceLineCommand(UUID productId, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountPercent,
            BigDecimal itbisRate, boolean itbisExempt) {
        this(productId, quantity, unitPrice, discountPercent, itbisRate, itbisExempt, null);
    }

    InvoiceLineCommand withUnitPrice(BigDecimal price) {
        return new InvoiceLineCommand(productId, quantity, price, discountPercent, itbisRate, itbisExempt, lot);
    }

    public InvoiceLineCommand withLot(String chosen) {
        return new InvoiceLineCommand(productId, quantity, unitPrice, discountPercent, itbisRate, itbisExempt, chosen);
    }

    /**
     * The same lines with the price from {@code prices}: whoever invoices does not decide it (the discount is there to
     * lower it). A product that is not there keeps its line (it already has its error).
     */
    public static List<InvoiceLineCommand> withUnitPrices(List<InvoiceLineCommand> lines, Map<UUID, BigDecimal> prices) {
        return lines.stream()
            .map(l -> prices.containsKey(l.productId()) ? l.withUnitPrice(prices.get(l.productId())) : l)
            .toList();
    }
}
