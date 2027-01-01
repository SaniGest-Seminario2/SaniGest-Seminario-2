package com.sanigest.purchasing.entity.embeddable;

import com.sanigest.purchasing.enums.category.WithholdingConcept;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

import java.math.BigDecimal;

/**
 * What was withheld in a payment (or in a cash document), with the rate that was applied: if the rate changes
 * later, what was already withheld does not. Each tax carries its four values or none. No money goes out for it: it
 * is owed to the DGII.
 */
@Embeddable
public class Withholding {

    @Enumerated(EnumType.STRING)
    @Column(name = "isr_concept", length = 30)
    private WithholdingConcept isrConcept;

    @Column(name = "isr_rate", precision = 5, scale = 2)
    private BigDecimal isrRate;

    @Column(name = "isr_base", precision = 18, scale = 2)
    private BigDecimal isrBase;

    @Column(name = "isr_amount", precision = 18, scale = 2)
    private BigDecimal isrAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "itbis_concept", length = 30)
    private WithholdingConcept itbisConcept;

    @Column(name = "itbis_rate", precision = 5, scale = 2)
    private BigDecimal itbisRate;

    @Column(name = "itbis_base", precision = 18, scale = 2)
    private BigDecimal itbisBase;

    @Column(name = "itbis_amount", precision = 18, scale = 2)
    private BigDecimal itbisAmount;

    public Withholding() {}

    public void withholdIsr(WithholdingConcept concept, BigDecimal rate, BigDecimal base) {
        isrConcept = concept;
        isrRate = PurchaseCalculator.roundToCents(rate);
        isrBase = PurchaseCalculator.roundToCents(base);
        isrAmount = percentOf(base, rate);
    }

    public void withholdItbis(WithholdingConcept concept, BigDecimal rate, BigDecimal base) {
        itbisConcept = concept;
        itbisRate = PurchaseCalculator.roundToCents(rate);
        itbisBase = PurchaseCalculator.roundToCents(base);
        itbisAmount = percentOf(base, rate);
    }

    private static BigDecimal percentOf(BigDecimal base, BigDecimal rate) {
        return PurchaseCalculator.roundToCents(base.multiply(rate).movePointLeft(2));
    }

    public WithholdingConcept getIsrConcept() { return isrConcept; }
    public BigDecimal getIsrRate() { return isrRate; }
    public BigDecimal getIsrBase() { return zeroIfNull(isrBase); }
    public BigDecimal getIsrAmount() { return zeroIfNull(isrAmount); }
    public WithholdingConcept getItbisConcept() { return itbisConcept; }
    public BigDecimal getItbisRate() { return itbisRate; }
    public BigDecimal getItbisBase() { return zeroIfNull(itbisBase); }
    public BigDecimal getItbisAmount() { return zeroIfNull(itbisAmount); }
    public BigDecimal getTotal() { return getIsrAmount().add(getItbisAmount()); }

    private static BigDecimal zeroIfNull(BigDecimal value) {
        return value == null ? PurchaseCalculator.ZERO : value;
    }

    /** No amounts. */
    @Override
    public String toString() {
        return "Withholding[isr=" + isrConcept + ", itbis=" + itbisConcept + "]";
    }
}
