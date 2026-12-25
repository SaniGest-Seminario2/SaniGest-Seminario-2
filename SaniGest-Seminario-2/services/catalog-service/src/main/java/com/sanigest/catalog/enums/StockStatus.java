package com.sanigest.catalog.enums;

import java.math.BigDecimal;

/**
 * Existencias frente al mínimo. {@code ProductSpecifications} aplica la misma regla en SQL para filtrar: cambiar ambas
 * a la vez.
 */
public enum StockStatus {
    AVAILABLE, AT_MINIMUM, LOW, OUT_OF_STOCK;

    /** @param minStock {@code null} equivale a 0 */
    public static StockStatus of(BigDecimal currentStock, BigDecimal minStock) {
        if (currentStock.signum() == 0) return OUT_OF_STOCK;
        int comparison = currentStock.compareTo(minStock == null ? BigDecimal.ZERO : minStock);
        return comparison < 0 ? LOW : comparison == 0 ? AT_MINIMUM : AVAILABLE;
    }
}
