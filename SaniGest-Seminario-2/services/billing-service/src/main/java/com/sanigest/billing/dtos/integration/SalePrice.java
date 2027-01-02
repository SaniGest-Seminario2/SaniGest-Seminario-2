package com.sanigest.billing.dtos.integration;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * Price of an item in a document, without ITBIS. The ones looked up, and the agreed ones, are for the item's own unit.
 *
 * @param priceListId   the customer's price list that gives it; {@code null}: it is the item's own one
 * @param priceListName {@code null} like {@code priceListId}
 */
public record SalePrice(BigDecimal unitPrice, UUID priceListId, String priceListName) {

    private static final int OWN_UNIT_DECIMALS = 10;

    /** Of a unit that holds {@code factor} of the item's own. */
    public SalePrice of(BigDecimal factor) {
        if (factor.compareTo(BigDecimal.ONE) == 0 && unitPrice.scale() <= 2) return this;
        return new SalePrice(unitPrice.multiply(factor).setScale(2, RoundingMode.HALF_UP), priceListId, priceListName);
    }

    /** The opposite of {@link #of}, with enough decimals to get back the same price. */
    public SalePrice ofOwnUnit(BigDecimal factor) {
        if (factor.compareTo(BigDecimal.ONE) == 0) return this;
        return new SalePrice(unitPrice.divide(factor, OWN_UNIT_DECIMALS, RoundingMode.HALF_UP), priceListId, priceListName);
    }

    public static SalePrice own(BigDecimal unitPrice) {
        return new SalePrice(unitPrice, null, null);
    }
}
