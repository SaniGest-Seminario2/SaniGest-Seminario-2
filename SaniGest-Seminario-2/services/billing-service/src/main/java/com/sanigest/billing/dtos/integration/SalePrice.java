package com.sanigest.billing.dtos.integration;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Price of an item in a document, without ITBIS.
 *
 * @param priceListId   the customer's price list that gives it; {@code null}: it is the item's own one
 * @param priceListName {@code null} like {@code priceListId}
 */
public record SalePrice(BigDecimal unitPrice, UUID priceListId, String priceListName) {

    public static SalePrice own(BigDecimal unitPrice) {
        return new SalePrice(unitPrice, null, null);
    }
}
