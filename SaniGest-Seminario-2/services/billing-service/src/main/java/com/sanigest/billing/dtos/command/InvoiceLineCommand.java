package com.sanigest.billing.dtos.command;

import com.sanigest.billing.dtos.integration.SalePrice;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Line already interpreted. A value that could not be interpreted arrives as {@code null} and its error is already recorded.
 *
 * @param lot the one all of the quantity leaves from, only in an invoice; {@code null}: what expires first
 * @param serials one for each unit, only in an invoice of a product with serial numbers
 * @param priceListId the customer's price list that gave the price; {@code null}: it is the item's own one. Like {@code priceListName},
 * it does not come from whoever invoices
 */
public record InvoiceLineCommand(
    UUID productId,
    BigDecimal quantity,
    BigDecimal unitPrice,
    BigDecimal discountPercent,
    BigDecimal itbisRate,
    boolean itbisExempt,
    String lot,
    List<String> serials,
    UUID priceListId,
    String priceListName
) {

    public static final int MAX_LOT = 60;

    public InvoiceLineCommand(UUID productId, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountPercent,
            BigDecimal itbisRate, boolean itbisExempt) {
        this(productId, quantity, unitPrice, discountPercent, itbisRate, itbisExempt, null, List.of(), null, null);
    }

    public InvoiceLineCommand withPrice(SalePrice price) {
        return new InvoiceLineCommand(productId, quantity, price.unitPrice(), discountPercent, itbisRate, itbisExempt, lot, serials,
            price.priceListId(), price.priceListName());
    }

    public InvoiceLineCommand withLot(String chosen) {
        return new InvoiceLineCommand(productId, quantity, unitPrice, discountPercent, itbisRate, itbisExempt, chosen, serials,
            priceListId, priceListName);
    }

    public InvoiceLineCommand withSerials(List<String> chosen) {
        return new InvoiceLineCommand(productId, quantity, unitPrice, discountPercent, itbisRate, itbisExempt, lot,
            List.copyOf(chosen), priceListId, priceListName);
    }

    /**
     * The same lines with the price from {@code prices}: whoever invoices does not decide it (the discount is there to
     * lower it). A product that is not there keeps its line (it already has its error).
     */
    public static List<InvoiceLineCommand> withUnitPrices(List<InvoiceLineCommand> lines, Map<UUID, SalePrice> prices) {
        return lines.stream()
            .map(command -> prices.containsKey(command.productId())
                ? command.withPrice(prices.get(command.productId())) : command)
            .toList();
    }

    /** Units of each item, adding up its lines: a price for a quantity looks at the whole document. */
    public static Map<UUID, BigDecimal> quantities(List<InvoiceLineCommand> lines) {
        var quantities = new LinkedHashMap<UUID, BigDecimal>();
        lines.forEach(line -> quantities.merge(line.productId(), line.quantity(), BigDecimal::add));
        return quantities;
    }
}
