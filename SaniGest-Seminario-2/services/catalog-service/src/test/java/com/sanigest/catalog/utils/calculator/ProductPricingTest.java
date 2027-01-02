package com.sanigest.catalog.utils.calculator;

import static com.sanigest.catalog.support.ProductCommands.dec;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** Same cases as the frontend's {@code productRules.test.ts}: both must give the same result. */
class ProductPricingTest {

    @Test
    void finalPriceAddsTaxRoundingHalfUp() {
        assertEquals(dec("1475.00"), ProductPricing.finalPrice(dec("1250.00"), dec("18.00")));
        assertEquals(dec("20.00"), ProductPricing.finalPrice(dec("20.00"), dec("0.00")));
        // 0.25 × 1.18 = 0.295
        assertEquals(dec("0.30"), ProductPricing.finalPrice(dec("0.25"), dec("18.00")));
    }

    @Test
    void profitAndMarginMayBeNegativeAndMarginNeedsAPrice() {
        assertEquals(dec("400.00"), ProductPricing.grossProfit(dec("1250.00"), dec("850.00")));
        assertEquals(dec("32.00"), ProductPricing.grossMargin(dec("1250.00"), dec("850.00")));
        assertEquals(dec("-50.00"), ProductPricing.grossProfit(dec("100.00"), dec("150.00")));
        assertEquals(dec("-50.00"), ProductPricing.grossMargin(dec("100.00"), dec("150.00")));
        assertEquals(dec("33.33"), ProductPricing.grossMargin(dec("3.00"), dec("2.00")));
        assertNull(ProductPricing.grossMargin(dec("0.00"), dec("10.00")));
    }

    @Test
    void stockValueUsesTheCost() {
        assertEquals(dec("2550.00"), ProductPricing.stockValue(dec("3"), dec("850.00")));
        // 2.5 × 0.33 = 0.825
        assertEquals(dec("0.83"), ProductPricing.stockValue(dec("2.5"), dec("0.33")));
        assertEquals(dec("0.00"), ProductPricing.stockValue(dec("0"), dec("850.00")));
    }
}
