package com.sanigest.billing.dtos.command;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Line already interpreted. A value that could not be interpreted arrives as {@code null} and its error is already recorded.
 *
 * @param lot the one all of the quantity leaves from, only in an invoice; {@code null}: what expires first
 * @param serials one for each unit, only in an invoice of a product with serial numbers
 */
public record InvoiceLineCommand(
    UUID productId,
    BigDecimal quantity,
    BigDecimal unitPrice,
    BigDecimal discountPercent,
    BigDecimal itbisRate,
    boolean itbisExempt,
    String lot,
    List<String> serials
) {

    public static final int MAX_LOT = 60;

    public InvoiceLineCommand(UUID productId, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountPercent,
            BigDecimal itbisRate, boolean itbisExempt) {
        this(productId, quantity, unitPrice, discountPercent, itbisRate, itbisExempt, null, List.of());
    }

    InvoiceLineCommand withUnitPrice(BigDecimal price) {
        return new InvoiceLineCommand(productId, quantity, price, discountPercent, itbisRate, itbisExempt, lot, serials);
    }

    public InvoiceLineCommand withLot(String chosen) {
        return new InvoiceLineCommand(productId, quantity, unitPrice, discountPercent, itbisRate, itbisExempt, chosen, serials);
    }

    public InvoiceLineCommand withSerials(List<String> chosen) {
        return new InvoiceLineCommand(productId, quantity, unitPrice, discountPercent, itbisRate, itbisExempt, lot, List.copyOf(chosen));
    }

    /**
     * The same lines with the price from {@code prices}: whoever invoices does not decide it (the discount is there to
     * lower it). A product that is not there keeps its line (it already has its error).
     */
    public static List<InvoiceLineCommand> withUnitPrices(List<InvoiceLineCommand> lines, Map<UUID, BigDecimal> prices) {
        return lines.stream()
            .map(command -> prices.containsKey(command.productId())
                ? command.withUnitPrice(prices.get(command.productId())) : command)
            .toList();
    }
}
