package com.sanigest.gateway.dtos;

/** Line of a purchase ({@code productId}, {@code productName}) or of an asset ({@code description}). */
public record PurchaseLineBody(
    String productId,
    String productName,
    String description,
    String quantity,
    String unitCost,
    String discountPercent,
    String itbisRate,
    String subtotal,
    String discount,
    String itbis,
    String total
) {}
