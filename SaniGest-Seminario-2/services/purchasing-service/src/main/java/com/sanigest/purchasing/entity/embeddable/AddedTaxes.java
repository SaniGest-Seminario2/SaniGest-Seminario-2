package com.sanigest.purchasing.entity.embeddable;

import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;

/**
 * What a supplier's document adds to its total besides the amount and its ITBIS, in the 606's columns. {@code null} is
 * zero: earlier records do not separate them.
 *
 * @param selectiveTax selective consumption tax
 * @param otherTaxes   other taxes or fees
 * @param legalTip     legal tip
 */
@Embeddable
public record AddedTaxes(
    @Column(name = "selective_tax", updatable = false, precision = 18, scale = 2) BigDecimal selectiveTax,
    @Column(name = "other_taxes", updatable = false, precision = 18, scale = 2) BigDecimal otherTaxes,
    @Column(name = "legal_tip", updatable = false, precision = 18, scale = 2) BigDecimal legalTip
) {

    public static final AddedTaxes NONE = new AddedTaxes(null, null, null);

    public AddedTaxes {
        selectiveTax = selectiveTax == null ? PurchaseCalculator.ZERO : selectiveTax;
        otherTaxes = otherTaxes == null ? PurchaseCalculator.ZERO : otherTaxes;
        legalTip = legalTip == null ? PurchaseCalculator.ZERO : legalTip;
    }

    public BigDecimal total() {
        return selectiveTax.add(otherTaxes).add(legalTip);
    }

    public AddedTaxes plus(AddedTaxes other) {
        return new AddedTaxes(selectiveTax.add(other.selectiveTax), otherTaxes.add(other.otherTaxes),
            legalTip.add(other.legalTip));
    }

    public AddedTaxes negate() {
        return new AddedTaxes(selectiveTax.negate(), otherTaxes.negate(), legalTip.negate());
    }

    /** No amounts. */
    @Override
    public String toString() {
        return "AddedTaxes[]";
    }
}
