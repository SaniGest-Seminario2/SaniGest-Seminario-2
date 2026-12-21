package com.sanigest.gateway.dtos;

/** Línea de una compra ({@code productId}, {@code productName}) o de un activo ({@code description}). */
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
