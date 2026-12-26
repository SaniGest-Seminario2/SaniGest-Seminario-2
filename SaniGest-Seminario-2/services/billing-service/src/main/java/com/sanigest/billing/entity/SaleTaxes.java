package com.sanigest.billing.entity;

import com.sanigest.billing.policy.InvoiceCalculator;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Lo que una factura cobra además del importe y su ITBIS, que el 607 pide por separado. Se suma al total; no es ingreso de la
 * empresa. {@code null} es cero: las facturas anteriores no lo tienen.
 *
 * @param selectiveTax impuesto selectivo al consumo
 * @param otherTaxes   otros impuestos o tasas (la CDT de telecomunicaciones, por ejemplo)
 * @param legalTip     propina legal (Ley 54-32)
 */
@Embeddable
public record SaleTaxes(
    @Column(name = "selective_tax", precision = 18, scale = 2) BigDecimal selectiveTax,
    @Column(name = "other_taxes", precision = 18, scale = 2) BigDecimal otherTaxes,
    @Column(name = "legal_tip", precision = 18, scale = 2) BigDecimal legalTip
) {

    public static final SaleTaxes NONE = new SaleTaxes(null, null, null);

    public SaleTaxes {
        selectiveTax = money(selectiveTax);
        otherTaxes = money(otherTaxes);
        legalTip = money(legalTip);
    }

    /** Lo que se suma al total. */
    public BigDecimal added() {
        return selectiveTax.add(otherTaxes).add(legalTip);
    }

    /**
     * La parte de una nota de crédito, en proporción al importe sin ITBIS que acredita: la diferencia entre lo acreditado
     * después y antes, para que varias notas parciales sumen exactamente lo facturado.
     *
     * @param before   importe sin ITBIS que acreditaron las notas anteriores
     * @param credited el de esta nota
     * @param invoiced el de la factura
     */
    public SaleTaxes credited(BigDecimal before, BigDecimal credited, BigDecimal invoiced) {
        if (invoiced.signum() == 0) return NONE;
        return upTo(before.add(credited), invoiced).plus(upTo(before, invoiced).negate());
    }

    private SaleTaxes upTo(BigDecimal credited, BigDecimal invoiced) {
        return new SaleTaxes(share(selectiveTax, credited, invoiced), share(otherTaxes, credited, invoiced),
            share(legalTip, credited, invoiced));
    }

    public SaleTaxes plus(SaleTaxes o) {
        return new SaleTaxes(selectiveTax.add(o.selectiveTax), otherTaxes.add(o.otherTaxes), legalTip.add(o.legalTip));
    }

    public SaleTaxes negate() {
        return new SaleTaxes(selectiveTax.negate(), otherTaxes.negate(), legalTip.negate());
    }

    private static BigDecimal share(BigDecimal tax, BigDecimal credited, BigDecimal invoiced) {
        return tax.multiply(credited).divide(invoiced, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? InvoiceCalculator.ZERO : value;
    }

    /** Sin importes. */
    @Override
    public String toString() {
        return "SaleTaxes[]";
    }
}
