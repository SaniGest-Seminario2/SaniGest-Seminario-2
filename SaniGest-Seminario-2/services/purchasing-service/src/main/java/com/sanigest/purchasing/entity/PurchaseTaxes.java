package com.sanigest.purchasing.entity;

import com.sanigest.purchasing.policy.PurchaseCalculator;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Lo que pide el 606 de una factura además del ITBIS facturado, con los importes que trae el documento. Los tres primeros se
 * suman a su total; los dos últimos dicen qué parte del ITBIS facturado no se adelanta entera. {@code null} es cero: los
 * registros anteriores no los tienen.
 *
 * @param selectiveTax      impuesto selectivo al consumo
 * @param otherTaxes        otros impuestos o tasas (la CDT de telecomunicaciones, por ejemplo)
 * @param legalTip          propina legal (Ley 54-32)
 * @param itbisToCost       ITBIS llevado directamente al costo: no se adelanta
 * @param itbisProportional ITBIS sujeto a proporcionalidad (art. 349): lo que se admite se decide al declarar
 */
@Embeddable
public record PurchaseTaxes(
    @Column(name = "selective_tax", precision = 18, scale = 2) BigDecimal selectiveTax,
    @Column(name = "other_taxes", precision = 18, scale = 2) BigDecimal otherTaxes,
    @Column(name = "legal_tip", precision = 18, scale = 2) BigDecimal legalTip,
    @Column(name = "itbis_to_cost", precision = 18, scale = 2) BigDecimal itbisToCost,
    @Column(name = "itbis_proportional", precision = 18, scale = 2) BigDecimal itbisProportional
) {

    public static final PurchaseTaxes NONE = new PurchaseTaxes(null, null, null, null, null);

    public PurchaseTaxes {
        selectiveTax = money(selectiveTax);
        otherTaxes = money(otherTaxes);
        legalTip = money(legalTip);
        itbisToCost = money(itbisToCost);
        itbisProportional = money(itbisProportional);
    }

    /** Lo que se suma al total de la factura. */
    public BigDecimal added() {
        return addedTaxes().total();
    }

    public AddedTaxes addedTaxes() {
        return new AddedTaxes(selectiveTax, otherTaxes, legalTip);
    }

    /** Lo que cuesta la operación además de su importe sin ITBIS: no se recupera de la DGII. */
    public BigDecimal extraCost() {
        return added().add(itbisToCost);
    }

    /**
     * Los de una nota del proveedor: los que suma son los suyos ({@code added}) y su ITBIS se reparte como el de la factura
     * que modifica. Sin esto, la nota de una factura con el ITBIS al costo restaría un adelanto que nunca se hizo.
     */
    public PurchaseTaxes ofNote(AddedTaxes added, BigDecimal noteItbis, BigDecimal invoiceItbis) {
        if (invoiceItbis.signum() == 0) return of(added, null, null);
        BigDecimal toCost = share(itbisToCost, noteItbis, invoiceItbis);
        // Dos mitades redondeadas hacia arriba no pueden sumar más que el ITBIS de la nota.
        BigDecimal proportional = share(itbisProportional, noteItbis, invoiceItbis).min(noteItbis.subtract(toCost));
        return of(added, toCost, proportional);
    }

    private static PurchaseTaxes of(AddedTaxes added, BigDecimal itbisToCost, BigDecimal itbisProportional) {
        return new PurchaseTaxes(added.selectiveTax(), added.otherTaxes(), added.legalTip(), itbisToCost, itbisProportional);
    }

    public PurchaseTaxes plus(PurchaseTaxes other) {
        return new PurchaseTaxes(selectiveTax.add(other.selectiveTax), otherTaxes.add(other.otherTaxes),
            legalTip.add(other.legalTip), itbisToCost.add(other.itbisToCost), itbisProportional.add(other.itbisProportional));
    }

    public PurchaseTaxes negate() {
        return new PurchaseTaxes(selectiveTax.negate(), otherTaxes.negate(), legalTip.negate(), itbisToCost.negate(),
            itbisProportional.negate());
    }

    private static BigDecimal share(BigDecimal part, BigDecimal note, BigDecimal invoice) {
        return part.multiply(note).divide(invoice, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? PurchaseCalculator.ZERO : value;
    }

    /** Sin importes. */
    @Override
    public String toString() {
        return "PurchaseTaxes[]";
    }
}
