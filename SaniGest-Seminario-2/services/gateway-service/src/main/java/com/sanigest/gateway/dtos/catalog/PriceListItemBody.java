package com.sanigest.gateway.dtos.catalog;

import org.jspecify.annotations.Nullable;

/**
 * Price of a list.
 *
 * @param productId   the item it is for; {@code null} in one of a category, like {@code productName} and {@code productSku}
 * @param categoryId  {@code null} in one of an item
 * @param fixedPrice  without ITBIS; {@code null} with a percentage
 * @param percent     what is added to the item's own price: {@code -10} is 10 % less; {@code null} with a fixed price
 * @param minQuantity {@code null}: any quantity
 */
public record PriceListItemBody(
    @Nullable String productId,
    @Nullable String productName,
    @Nullable String productSku,
    @Nullable String categoryId,
    @Nullable String fixedPrice,
    @Nullable String percent,
    @Nullable String minQuantity
) {}
