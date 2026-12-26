package com.sanigest.purchasing.entity;

import com.sanigest.purchasing.enums.WithholdingConcept;
import com.sanigest.purchasing.policy.PurchaseCalculator;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

import java.math.BigDecimal;

/**
 * Lo retenido en un pago (o en un registro de contado), con la tasa que se aplicó: si la tasa cambia después, lo ya
 * retenido no. Cada impuesto lleva sus cuatro datos o ninguno. No sale dinero por ello: se le debe a la DGII.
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
        isrRate = PurchaseCalculator.round2(rate);
        isrBase = PurchaseCalculator.round2(base);
        isrAmount = percent(base, rate);
    }

    public void withholdItbis(WithholdingConcept concept, BigDecimal rate, BigDecimal base) {
        itbisConcept = concept;
        itbisRate = PurchaseCalculator.round2(rate);
        itbisBase = PurchaseCalculator.round2(base);
        itbisAmount = percent(base, rate);
    }

    private static BigDecimal percent(BigDecimal base, BigDecimal rate) {
        return PurchaseCalculator.round2(base.multiply(rate).movePointLeft(2));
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

    /** Sin importes. */
    @Override
    public String toString() {
        return "Withholding[isr=" + isrConcept + ", itbis=" + itbisConcept + "]";
    }
}
