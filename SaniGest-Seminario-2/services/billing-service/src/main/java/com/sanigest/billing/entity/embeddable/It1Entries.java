package com.sanigest.billing.entity.embeddable;

import com.sanigest.billing.utils.calculator.InvoiceCalculator;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What the company enters in its IT-1 draft because SaniGest does not know it ({@code It1Draft} in tax_report.proto).
 * {@code null} is zero.
 *
 * @param stateWithheld the part of what customers withheld that the State withheld
 * @param newCredit     credit balance the draft gave when it was saved
 */
@Embeddable
public record It1Entries(
    @Column(name = "import_itbis", nullable = false, precision = 18, scale = 2) BigDecimal importItbis,
    @Column(name = "import_itbis_proportional", nullable = false, precision = 18, scale = 2) BigDecimal importItbisProportional,
    @Column(name = "adjustment_count", nullable = false) int adjustmentCount,
    @Column(name = "adjustment_amount", nullable = false, precision = 18, scale = 2) BigDecimal adjustmentAmount,
    @Column(name = "card_withheld", nullable = false, precision = 18, scale = 2) BigDecimal cardWithheld,
    @Column(name = "state_withheld", nullable = false, precision = 18, scale = 2) BigDecimal stateWithheld,
    @Column(nullable = false, precision = 18, scale = 2) BigDecimal compensable,
    @Column(name = "previous_credit", nullable = false, precision = 18, scale = 2) BigDecimal previousCredit,
    @Column(name = "payments_on_account", nullable = false, precision = 18, scale = 2) BigDecimal paymentsOnAccount,
    @Column(nullable = false, precision = 18, scale = 2) BigDecimal compensations,
    @Column(name = "withholding_payments_on_account", nullable = false, precision = 18, scale = 2)
    BigDecimal withholdingPaymentsOnAccount,
    @Column(name = "new_credit", nullable = false, precision = 18, scale = 2) BigDecimal newCredit
) {

    public It1Entries {
        importItbis = roundToCents(importItbis);
        importItbisProportional = roundToCents(importItbisProportional);
        adjustmentAmount = roundToCents(adjustmentAmount);
        cardWithheld = roundToCents(cardWithheld);
        stateWithheld = roundToCents(stateWithheld);
        compensable = roundToCents(compensable);
        previousCredit = roundToCents(previousCredit);
        paymentsOnAccount = roundToCents(paymentsOnAccount);
        compensations = roundToCents(compensations);
        withholdingPaymentsOnAccount = roundToCents(withholdingPaymentsOnAccount);
        newCredit = roundToCents(newCredit);
    }

    /** The amounts, by their name in the API. */
    public Map<String, BigDecimal> amounts() {
        var amounts = new LinkedHashMap<String, BigDecimal>();
        amounts.put("importItbis", importItbis);
        amounts.put("importItbisProportional", importItbisProportional);
        amounts.put("adjustmentAmount", adjustmentAmount);
        amounts.put("cardWithheld", cardWithheld);
        amounts.put("stateWithheld", stateWithheld);
        amounts.put("compensable", compensable);
        amounts.put("previousCredit", previousCredit);
        amounts.put("paymentsOnAccount", paymentsOnAccount);
        amounts.put("compensations", compensations);
        amounts.put("withholdingPaymentsOnAccount", withholdingPaymentsOnAccount);
        amounts.put("newCredit", newCredit);
        return amounts;
    }

    private static BigDecimal roundToCents(BigDecimal value) {
        return value == null ? InvoiceCalculator.ZERO : value;
    }

    /** No amounts. */
    @Override
    public String toString() {
        return "It1Entries[]";
    }
}
