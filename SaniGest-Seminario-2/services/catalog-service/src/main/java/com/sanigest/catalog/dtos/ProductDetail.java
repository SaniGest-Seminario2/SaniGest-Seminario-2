package com.sanigest.catalog.dtos;

import com.sanigest.catalog.entity.Product;

import java.util.Objects;

/**
 * Ficha de un artículo. {@code mainSupplierName} viene de Purchasing Service: {@code null} si no tiene proveedor o si
 * no se pudo consultar (por ejemplo, un rol sin {@code SUPPLIERS_READ}).
 * <p>
 * {@code costVisible}: si el usuario tiene {@code PRODUCTS_COST_READ}. Sin él la respuesta va sin costo, beneficio,
 * margen ni valor de las existencias.
 */
public record ProductDetail(Product product, String mainSupplierName, boolean costVisible) {

    public ProductDetail {
        Objects.requireNonNull(product, "product");
    }
}
