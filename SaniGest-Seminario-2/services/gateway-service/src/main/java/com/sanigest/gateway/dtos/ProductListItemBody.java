package com.sanigest.gateway.dtos;

/** Row of the list of products and services. See {@link ProductDetailBody}. */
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
    /** No prices or costs: an accidental log must not reveal them. */
    @Override
    public String toString() {
        return "ProductListItemBody[id=" + id + ", status=" + status + "]";
    }
}
