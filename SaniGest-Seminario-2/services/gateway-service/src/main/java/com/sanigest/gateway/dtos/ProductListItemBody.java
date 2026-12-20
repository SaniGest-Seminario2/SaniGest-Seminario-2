package com.sanigest.gateway.dtos;

/** Fila del listado de productos y servicios. Ver {@link ProductDetailBody}. */
public record ProductListItemBody(
    String id,
    String sku,
    String name,
    String type,
    String category,
    String cost,
    String price,
    String minStock,
    String currentStock,
    String stockStatus,
    String status
) {
    /** Sin precios ni costos: un log accidental no debe revelarlos. */
    @Override
    public String toString() {
        return "ProductListItemBody[id=" + id + ", status=" + status + "]";
    }
}
