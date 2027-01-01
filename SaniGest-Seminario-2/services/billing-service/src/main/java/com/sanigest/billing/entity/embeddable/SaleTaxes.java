package com.sanigest.billing.entity.embeddable;

import com.sanigest.billing.utils.calculator.InvoiceCalculator;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * What an invoice charges besides the amount and its ITBIS, which the 607 asks for separately. It is added to the total; it
 * is not the company's income. {@code null} is zero: earlier invoices do not have it.
 *
 * @param selectiveTax selective consumption tax
 * @param otherTaxes   other taxes or fees (the telecommunications CDT, for example)
 * @param legalTip     legal tip (Law 54-32)
 */
@Embeddable
public record SaleTaxes(
    @Column(name = "selective_tax", precision = 18, scale = 2) BigDecimal selectiveTax,
    @Column(name = "other_taxes", precision = 18, scale = 2) BigDecimal otherTaxes,
    @Column(name = "legal_tip", precision = 18, scale = 2) BigDecimal legalTip
) {

    public static final SaleTaxes NONE = new SaleTaxes(null, null, null);

    public SaleTaxes {
        selectiveTax = roundToCents(selectiveTax);
        otherTaxes = roundToCents(otherTaxes);
        legalTip = roundToCents(legalTip);
    }

    /** What is added to the total. */
    public BigDecimal added() {
        return selectiveTax.add(otherTaxes).add(legalTip);
    }

    /**
     * A credit note's share, in proportion to the amount without ITBIS it credits: the difference between what was
     * credited after and before, so that several partial notes add up exactly to what was invoiced.
     *
     * @param before   amount without ITBIS that the earlier notes credited
     * @param credited this note's
     * @param invoiced the invoice's
     */
    public SaleTaxes credited(BigDecimal before, BigDecimal credited, BigDecimal invoiced) {
        if (invoiced.signum() == 0) return NONE;
        return upTo(before.add(credited), invoiced).plus(upTo(before, invoiced).negate());
    }

    private SaleTaxes upTo(BigDecimal credited, BigDecimal invoiced) {
        return new SaleTaxes(share(selectiveTax, credited, invoiced), share(otherTaxes, credited, invoiced),
            share(legalTip, credited, invoiced));
    }

    public SaleTaxes plus(SaleTaxes other) {
        return new SaleTaxes(selectiveTax.add(other.selectiveTax), otherTaxes.add(other.otherTaxes),
            legalTip.add(other.legalTip));
    }

    public SaleTaxes negate() {
        return new SaleTaxes(selectiveTax.negate(), otherTaxes.negate(), legalTip.negate());
    }

    private static BigDecimal share(BigDecimal tax, BigDecimal credited, BigDecimal invoiced) {
        return tax.multiply(credited).divide(invoiced, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal roundToCents(BigDecimal value) {
        return value == null ? InvoiceCalculator.ZERO : value;
    }

    /** No amounts. */
    @Override
    public String toString() {
        return "SaleTaxes[]";
    }
}
