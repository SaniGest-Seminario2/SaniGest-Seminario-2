package com.sanigest.purchasing.entity;

import com.sanigest.purchasing.policy.PurchaseCalculator;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;

/**
 * Lo que un documento del proveedor suma a su total además del importe y su ITBIS, en las columnas del 606. {@code null} es
 * cero: los registros anteriores no los separan.
 *
 * @param selectiveTax impuesto selectivo al consumo
 * @param otherTaxes   otros impuestos o tasas
 * @param legalTip     propina legal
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

    /** Sin importes. */
    @Override
    public String toString() {
        return "AddedTaxes[]";
    }
}
