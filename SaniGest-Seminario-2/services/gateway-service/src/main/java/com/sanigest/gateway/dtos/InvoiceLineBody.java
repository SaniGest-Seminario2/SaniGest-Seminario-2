package com.sanigest.gateway.dtos;

/** Line of an invoice: product or service with its name, type and unit when saved ({@code unit} is {@code null} in old ones). */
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
    String total,
    String unit
) {}
