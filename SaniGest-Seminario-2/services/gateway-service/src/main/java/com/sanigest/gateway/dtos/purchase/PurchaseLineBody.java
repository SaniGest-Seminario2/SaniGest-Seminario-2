package com.sanigest.gateway.dtos.purchase;

import org.jspecify.annotations.Nullable;

/** Line of a purchase ({@code productId}, {@code productName}) or of an asset ({@code description}). */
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
    String total
) {}
