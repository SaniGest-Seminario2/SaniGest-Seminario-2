package com.sanigest.gateway.dtos.invoice;

import java.util.List;

import com.sanigest.contract.billing.v1.InvoiceProductType;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * Line of an invoice: product or service with its name, type and unit when saved ({@code unit} is {@code null} in old ones).
 * {@code lot} is the one chosen when invoicing; {@code null}: what expired first, or a product without lots.
 * {@code priceListName} is the customer's price list that gave the price; {@code null}: it is the item's own one.
 * {@code originalPrice}: the one the line would have had, if somebody set {@code unitPrice} by hand.
 * {@code serials}: one for each unit, if the product has serial numbers.
 * {@code unitFactor}: how many of the item's own unit, in which its stock is counted, {@code unit} held when saved.
 */
public record InvoiceLineBody(
    String productId,
    String productName,
    @AllowedValues(of = InvoiceProductType.class) String productType,
    String quantity,
    String unitPrice,
    String discountPercent,
    String itbisRate,
    boolean itbisExempt,
    String subtotal,
    String discount,
    String itbis,
    String total,
    @AllowedValues(of = ProductUnit.class) @Nullable String unit,
    @Nullable String lot,
    @Nullable String priceListId,
    @Nullable String priceListName,
    @Nullable String originalPrice,
    List<String> serials,
    String unitFactor
) {}
