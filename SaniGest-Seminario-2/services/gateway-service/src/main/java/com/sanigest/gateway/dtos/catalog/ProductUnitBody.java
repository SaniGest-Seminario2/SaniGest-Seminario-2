package com.sanigest.gateway.dtos.catalog;

import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * Another unit in which a product is bought or sold, besides its own, in which its stock is counted.
 *
 * @param factor how many of the product's own unit it holds: {@code "12"}
 */
public record ProductUnitBody(
    @AllowedValues(of = ProductUnit.class) String unit,
    String factor,
    @Nullable String barcode,
    boolean forPurchase,
    boolean forSale
) {}
