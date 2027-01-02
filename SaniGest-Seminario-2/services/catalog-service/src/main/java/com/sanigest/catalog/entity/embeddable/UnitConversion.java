package com.sanigest.catalog.entity.embeddable;

import com.sanigest.catalog.enums.type.ProductUnit;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

import java.math.BigDecimal;

/**
 * Another unit in which a product is bought or sold, besides its own.
 *
 * @param factor  how many of the product's own unit it holds: 12 in a box of 12
 * @param barcode of the whole unit, like the one printed on the box; {@code null} without one
 */
@Embeddable
public record UnitConversion(
    @Column(name = "company_id", nullable = false)
    long companyId,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    ProductUnit unit,

    @Column(nullable = false, precision = 16, scale = 6)
    BigDecimal factor,

    @Column(length = 50)
    String barcode,

    @Column(name = "for_purchase", nullable = false)
    boolean forPurchase,

    @Column(name = "for_sale", nullable = false)
    boolean forSale
) {
    public static final int FACTOR_DECIMALS = 6;

    public UnitConversion {
        // The one the database returns: without it, saving the same factor would count as a change.
        if (factor != null && factor.scale() < FACTOR_DECIMALS) factor = factor.setScale(FACTOR_DECIMALS);
    }

    /** What a variant takes from its parent: the barcode is of each one. */
    public UnitConversion withoutBarcode() {
        return new UnitConversion(companyId, unit, factor, null, forPurchase, forSale);
    }
}
