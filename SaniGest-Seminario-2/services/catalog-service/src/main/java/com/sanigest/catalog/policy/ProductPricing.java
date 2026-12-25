package com.sanigest.catalog.policy;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Valores calculados de un artículo, con 2 decimales y redondeo HALF_UP. Código puro. El frontend muestra los mismos
 * cálculos como vista previa ({@code model/pricing.ts}).
 */
public final class ProductPricing {

    private static final int MONEY_SCALE = 2;

    private ProductPricing() {}

    /** Precio con ITBIS. {@code taxRate} en %. */
    public static BigDecimal finalPrice(BigDecimal price, BigDecimal taxRate) {
        return round(price.add(price.multiply(taxRate).movePointLeft(2)));
    }

    /** Beneficio por unidad; negativo si se vende por debajo del costo (se permite). */
    public static BigDecimal grossProfit(BigDecimal price, BigDecimal cost) {
        return round(price.subtract(cost));
    }

    /** Beneficio sobre el precio, en %; {@code null} con precio 0. */
    public static BigDecimal grossMargin(BigDecimal price, BigDecimal cost) {
        if (price.signum() == 0) return null;
        return price.subtract(cost).movePointRight(2).divide(price, MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /** Existencias valoradas al costo. */
    public static BigDecimal stockValue(BigDecimal currentStock, BigDecimal cost) {
        return round(currentStock.multiply(cost));
    }

    private static BigDecimal round(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }
}
