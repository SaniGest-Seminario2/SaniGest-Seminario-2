package com.sanigest.purchasing.dtos.command;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Line already parsed: {@code productId} in purchases, {@code description} in assets. A value that could not
 * be parsed arrives as {@code null} and its error is already recorded.
 *
 * @param unit       the one of {@code quantity} and {@code unitCost}; {@code null}: the product's own
 * @param unitFactor how many of the product's own unit it holds. It does not come from whoever records the purchase
 */
public record PurchaseLineCommand(
    UUID productId,
    String description,
    BigDecimal quantity,
    BigDecimal unitCost,
    BigDecimal discountPercent,
    BigDecimal itbisRate,
    String unit,
    BigDecimal unitFactor
) {

    /** In the product's own unit, or without a product. */
    public PurchaseLineCommand(UUID productId, String description, BigDecimal quantity, BigDecimal unitCost, BigDecimal discountPercent,
            BigDecimal itbisRate) {
        this(productId, description, quantity, unitCost, discountPercent, itbisRate, null, BigDecimal.ONE);
    }

    public PurchaseLineCommand withUnit(String chosen, BigDecimal factor) {
        return new PurchaseLineCommand(productId, description, quantity, unitCost, discountPercent, itbisRate, chosen, factor);
    }
}
