package com.sanigest.billing.dtos.command;

import com.sanigest.billing.dtos.integration.SalePrice;
import com.sanigest.validation.format.UnitQuantity;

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
 * @param manualPrice   {@code unitPrice} was set by hand, instead of coming from the lists or the catalog
 * @param originalPrice the one it would have had; {@code null} until it is known, and without {@code manualPrice}
 * @param unit          the one of {@code quantity} and {@code unitPrice}; {@code null}: the product's own
 * @param unitFactor    how many of the product's own unit it holds. It does not come from whoever invoices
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
    String priceListName,
    boolean manualPrice,
    BigDecimal originalPrice,
    String unit,
    BigDecimal unitFactor
) {

    public static final int MAX_LOT = 60;

    public InvoiceLineCommand(UUID productId, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountPercent,
            BigDecimal itbisRate, boolean itbisExempt) {
        this(productId, quantity, unitPrice, discountPercent, itbisRate, itbisExempt, null, List.of(), null, null, false, null, null,
            BigDecimal.ONE);
    }

    /** From the lists or the catalog. */
    public InvoiceLineCommand withPrice(SalePrice price) {
        return new InvoiceLineCommand(productId, quantity, price.unitPrice(), discountPercent, itbisRate, itbisExempt, lot, serials,
            price.priceListId(), price.priceListName(), false, null, unit, unitFactor);
    }

    /** Keeps {@code unitPrice}, which was set by hand. */
    public InvoiceLineCommand withManualPrice(BigDecimal original) {
        return new InvoiceLineCommand(productId, quantity, unitPrice, discountPercent, itbisRate, itbisExempt, lot, serials, null, null, true,
            original, unit, unitFactor);
    }

    public InvoiceLineCommand withLot(String chosen) {
        return new InvoiceLineCommand(productId, quantity, unitPrice, discountPercent, itbisRate, itbisExempt, chosen, serials,
            priceListId, priceListName, manualPrice, originalPrice, unit, unitFactor);
    }

    public InvoiceLineCommand withSerials(List<String> chosen) {
        return new InvoiceLineCommand(productId, quantity, unitPrice, discountPercent, itbisRate, itbisExempt, lot,
            List.copyOf(chosen), priceListId, priceListName, manualPrice, originalPrice, unit, unitFactor);
    }

    public InvoiceLineCommand withUnit(String chosen, BigDecimal factor) {
        return new InvoiceLineCommand(productId, quantity, unitPrice, discountPercent, itbisRate, itbisExempt, lot, serials,
            priceListId, priceListName, manualPrice, originalPrice, chosen, factor);
    }

    /** What it takes from the stock. */
    public BigDecimal ownUnitQuantity() {
        return UnitQuantity.toOwnUnit(quantity, unitFactor);
    }

    /**
     * The same lines with the price from {@code prices}, which are for the product's own unit, except in the ones set by hand, which say
     * the price they replace. Setting by hand the same one changes nothing. A product that is not there keeps its line (it already has
     * its error).
     */
    public static List<InvoiceLineCommand> withUnitPrices(List<InvoiceLineCommand> lines, Map<UUID, SalePrice> prices) {
        return lines.stream()
            .map(command -> prices.containsKey(command.productId())
                ? command.priced(prices.get(command.productId()).of(command.unitFactor())) : command)
            .toList();
    }

    private InvoiceLineCommand priced(SalePrice price) {
        return manualPrice && unitPrice.compareTo(price.unitPrice()) != 0 ? withManualPrice(price.unitPrice()) : withPrice(price);
    }

    /** Of each item in its own unit, adding up its lines: a price for a quantity looks at the whole document. */
    public static Map<UUID, BigDecimal> quantities(List<InvoiceLineCommand> lines) {
        var quantities = new LinkedHashMap<UUID, BigDecimal>();
        lines.forEach(line -> quantities.merge(line.productId(), line.ownUnitQuantity(), BigDecimal::add));
        return quantities;
    }
}
