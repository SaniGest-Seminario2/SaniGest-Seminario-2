package com.sanigest.gateway.dtos.purchase;

import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * Line of a purchase ({@code productId}, {@code productName}) or of an asset ({@code description}). {@code unit} is the one of
 * {@code quantity} and {@code unitCost} ({@code null} in an asset and in old lines), and {@code unitFactor}, how many of the product's own
 * unit, in which its stock is counted, it held when saved.
 */
public record PurchaseLineBody(
    @Nullable String productId,
    @Nullable String productName,
    @Nullable String description,
    String quantity,
    String unitCost,
    String discountPercent,
    String itbisRate,
    String subtotal,
    String discount,
    String itbis,
    String total,
    @AllowedValues(of = ProductUnit.class) @Nullable String unit,
    String unitFactor
) {}
