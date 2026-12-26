package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Ficha de un producto o servicio. Dinero y cantidades son cadenas decimales (nunca {@code number}). Los opcionales sin
 * valor son {@code null}; también {@code grossMargin} con precio 0, {@code currentStock}, {@code stockStatus} y
 * {@code stockValue} sin control de existencias, y {@code mainSupplierName} si no se pudo consultar.
 * Sin {@code PRODUCTS_COST_READ} también lo son {@code cost}, {@code grossProfit}, {@code grossMargin} y {@code stockValue}.
 */
public record ProductDetailBody(
    String id,
    long companyId,
    String type,
    String name,
    String sku,
    String category,
    String barcode,
    String unit,
    String description,
    String cost,
    String price,
    String taxRate,
    boolean taxExempt,
    boolean trackInventory,
    String minStock,
    String maxStock,
    String location,
    String mainSupplierId,
    String mainSupplierName,
    String status,
    boolean availableForSale,
    boolean availableForPurchase,
    String finalPrice,
    String grossProfit,
    String grossMargin,
    String currentStock,
    String stockStatus,
    String stockValue,
    String createdBy,
    Instant createdAt,
    Instant updatedAt,
    long version
) {
    /** Sin precios ni costos: un log accidental no debe revelarlos. */
    @Override
    public String toString() {
        return "ProductDetailBody[id=" + id + ", companyId=" + companyId + "]";
    }
}
