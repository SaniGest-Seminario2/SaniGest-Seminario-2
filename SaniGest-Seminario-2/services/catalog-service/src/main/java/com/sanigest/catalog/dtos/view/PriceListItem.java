package com.sanigest.catalog.dtos.view;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * A price of a list.
 *
 * @param productId   the product it is for, or the parent of the variants it is for; {@code null} in one of a category
 * @param categoryId  {@code null} in one of a product
 * @param fixedPrice  without ITBIS; {@code null} with a percentage
 * @param percent     what is added to the item's own price, {@code -10} for 10 % less; {@code null} with a fixed price
 * @param minQuantity from how many units; 0 for any quantity
 * @param productName {@code null} in one of a category and in what is being saved, like {@code productSku}
 */
public record PriceListItem(UUID productId, UUID categoryId, BigDecimal fixedPrice, BigDecimal percent, BigDecimal minQuantity,
        String productName, String productSku) {

    public PriceListItem(UUID productId, UUID categoryId, BigDecimal fixedPrice, BigDecimal percent, BigDecimal minQuantity) {
        this(productId, categoryId, fixedPrice, percent, minQuantity, null, null);
    }

    public PriceListItem withProduct(UUID id) {
        return new PriceListItem(id, categoryId, fixedPrice, percent, minQuantity);
    }

    /** For the same item from the same quantity: a list has only one. */
    public boolean replaces(PriceListItem other) {
        return Objects.equals(productId, other.productId) && Objects.equals(categoryId, other.categoryId)
            && minQuantity.compareTo(other.minQuantity) == 0;
    }

    public boolean hasSameValue(PriceListItem other) {
        return isSame(fixedPrice, other.fixedPrice) && isSame(percent, other.percent);
    }

    private static boolean isSame(BigDecimal left, BigDecimal right) {
        return left == null || right == null ? left == right : left.compareTo(right) == 0;
    }
}
