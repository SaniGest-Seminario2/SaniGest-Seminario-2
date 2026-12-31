package com.sanigest.gateway.dtos;

import com.sanigest.contract.billing.v1.InvoiceProductType;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.gateway.openapi.Values;

import org.jspecify.annotations.Nullable;

/**
 * Line of an invoice: product or service with its name, type and unit when saved ({@code unit} is {@code null} in old ones).
 * {@code lot} is the one chosen when invoicing; {@code null}: what expired first, or a product without lots.
 */
public record InvoiceLineBody(
    String productId,
    String productName,
    @Values(of = InvoiceProductType.class) String productType,
    String quantity,
    String unitPrice,
    String discountPercent,
    String itbisRate,
    boolean itbisExempt,
    String subtotal,
    String discount,
    String itbis,
    String total,
    @Values(of = ProductUnit.class) @Nullable String unit,
    @Nullable String lot
) {}
