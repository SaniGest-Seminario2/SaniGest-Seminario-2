package com.sanigest.catalog.dtos.view;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What decides the price of an item.
 *
 * @param parentId       {@code null} if it is not a variant
 * @param categoryId     {@code null} without one
 * @param mainCategoryId {@code null} if its category is not a subcategory
 * @param price          its own one, without ITBIS
 */
public record PricedProduct(UUID id, UUID parentId, UUID categoryId, UUID mainCategoryId, BigDecimal price) {}
