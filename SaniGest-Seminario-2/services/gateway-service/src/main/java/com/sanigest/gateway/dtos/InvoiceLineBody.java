package com.sanigest.gateway.dtos;

/** Línea de una factura: producto o servicio con su nombre y tipo al guardar. */
public record InvoiceLineBody(
    String productId,
    String productName,
    String productType,
    String quantity,
    String unitPrice,
    String discountPercent,
    String itbisRate,
    boolean itbisExempt,
    String subtotal,
    String discount,
    String itbis,
    String total
) {}
