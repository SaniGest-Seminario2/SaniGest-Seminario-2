package com.sanigest.gateway.dtos.inventory;

import com.sanigest.contract.catalog.v1.StockMovementKind;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * Movement of the Kardex. {@code date} is that of the document; {@code quantity} and {@code value} are signed. The document is
 * the purchase, the invoice, the adjustment or the revaluation; the part, the credit note, the reception or the supplier note
 * that moved the goods. {@code costDifference}: what the units sold without having them ended up costing over what was
 * charged. {@code unitCost}, {@code value} and {@code costDifference} are {@code null} without {@code PRODUCTS_COST_READ}.
 */
public record KardexEntryBody(
    String id,
    String date,
    @AllowedValues(of = StockMovementKind.class) String kind,
    @Nullable String documentId,
    @Nullable String documentNumber,
    @Nullable String partId,
    @Nullable String partNumber,
    String warehouseId,
    String quantity,
    @Nullable String missing,
    @Nullable String unitCost,
    @Nullable String value,
    @Nullable String costDifference,
    KardexBalanceBody balance,
    @Nullable String notes
) {}
