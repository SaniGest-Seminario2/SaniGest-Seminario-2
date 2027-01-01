package com.sanigest.catalog.enums.status;

import java.math.BigDecimal;

/**
 * Stock compared with the minimum. {@code ProductSpecifications} applies the same rule in SQL to filter: change both
 * at once.
 */
public enum StockStatus {
    AVAILABLE, AT_MINIMUM, LOW, OUT_OF_STOCK;

    /** @param minStock {@code null} is the same as 0 */
    public static StockStatus of(BigDecimal currentStock, BigDecimal minStock) {
        if (currentStock.signum() <= 0) return OUT_OF_STOCK;
        int comparison = currentStock.compareTo(minStock == null ? BigDecimal.ZERO : minStock);
        return comparison < 0 ? LOW : comparison == 0 ? AT_MINIMUM : AVAILABLE;
    }
}
