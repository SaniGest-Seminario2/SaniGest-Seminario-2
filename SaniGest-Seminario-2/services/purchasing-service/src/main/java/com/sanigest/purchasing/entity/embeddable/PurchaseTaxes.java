package com.sanigest.purchasing.entity.embeddable;

import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * What the 606 asks for about an invoice besides the ITBIS invoiced, with the amounts the document carries. The first three
 * are added to its total; the last two say which part of the ITBIS invoiced is not fully creditable in advance. {@code null}
 * is zero: earlier records do not have them.
 *
 * @param selectiveTax      selective consumption tax
 * @param otherTaxes        other taxes or fees (the telecommunications CDT, for example)
 * @param legalTip          legal tip (Ley 54-32)
 * @param itbisToCost       ITBIS taken directly to cost: it is not creditable
 * @param itbisProportional ITBIS subject to proportionality (art. 349): what is accepted is decided when filing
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
        selectiveTax = roundToCents(selectiveTax);
        otherTaxes = roundToCents(otherTaxes);
        legalTip = roundToCents(legalTip);
        itbisToCost = roundToCents(itbisToCost);
        itbisProportional = roundToCents(itbisProportional);
    }

    /** What is added to the invoice's total. */
    public BigDecimal added() {
        return addedTaxes().total();
    }

    public AddedTaxes addedTaxes() {
        return new AddedTaxes(selectiveTax, otherTaxes, legalTip);
    }

    /** What the operation costs besides its amount without ITBIS: it is not recovered from the DGII. */
    public BigDecimal extraCost() {
        return added().add(itbisToCost);
    }

    /**
     * Those of a supplier's note: the ones that add up are its own ({@code added}) and its ITBIS is split like that of the
     * invoice it modifies. Without this, the note of an invoice with the ITBIS taken to cost would subtract a credit that
     * was never taken. It is the difference between the split before and after the note, so that several partial notes add
     * up exactly to the invoice.
     *
     * @param left ITBIS of the invoice left before this note ({@code SupplierNotePolicy.itbisLeft})
     */
    public PurchaseTaxes ofNote(SupplierNoteKind kind, AddedTaxes added, BigDecimal left, BigDecimal noteItbis,
            BigDecimal invoiceItbis) {
        if (invoiceItbis.signum() == 0) return of(added, null, null);
        boolean credit = kind == SupplierNoteKind.CREDIT;
        BigDecimal from = credit ? left.subtract(noteItbis) : left;
        BigDecimal to = credit ? left : left.add(noteItbis);
        BigDecimal costFrom = share(itbisToCost, from, invoiceItbis);
        BigDecimal costTo = share(itbisToCost, to, invoiceItbis);
        // Over what is not taken to cost: that way the two parts never add up to more than the note's ITBIS.
        BigDecimal rest = invoiceItbis.subtract(itbisToCost);
        BigDecimal proportional = rest.signum() == 0 ? PurchaseCalculator.ZERO
            : share(itbisProportional, to.subtract(costTo), rest)
                .subtract(share(itbisProportional, from.subtract(costFrom), rest));
        return of(added, costTo.subtract(costFrom), proportional);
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

    private static BigDecimal share(BigDecimal part, BigDecimal amount, BigDecimal whole) {
        return part.multiply(amount).divide(whole, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal roundToCents(BigDecimal value) {
        return value == null ? PurchaseCalculator.ZERO : value;
    }

    /** No amounts. */
    @Override
    public String toString() {
        return "PurchaseTaxes[]";
    }
}
