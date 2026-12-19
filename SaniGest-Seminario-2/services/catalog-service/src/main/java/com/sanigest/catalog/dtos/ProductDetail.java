package com.sanigest.catalog.dtos;

import com.sanigest.catalog.entity.Product;

import java.util.Objects;

/**
 * Ficha de un artículo. {@code mainSupplierName} viene de Purchasing Service: {@code null} si no tiene proveedor o si
 * no se pudo consultar (por ejemplo, un rol sin {@code SUPPLIERS_READ}).
 */
public record ProductDetail(Product product, String mainSupplierName) {

    public ProductDetail {
        Objects.requireNonNull(product, "product");
    }
}
