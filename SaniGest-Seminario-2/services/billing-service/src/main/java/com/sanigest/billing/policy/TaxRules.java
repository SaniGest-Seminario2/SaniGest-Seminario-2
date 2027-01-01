package com.sanigest.billing.policy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** DGII (Dominican Republic) ITBIS rules that invoicing applies, in a single place. */
public final class TaxRules {

    /** In %. Exempt items carry rate 0 and their own flag: it is not the same as taxed at 0% (exports). */
    public static final List<BigDecimal> ITBIS_RATES =
        List.of(new BigDecimal("18"), new BigDecimal("16"), BigDecimal.ZERO);

    /** Calendar days from the invoice in which a credit note still returns the ITBIS. */
    public static final int CREDIT_NOTE_ITBIS_DAYS = 30;

    private TaxRules() {}

    public static boolean isItbisRate(BigDecimal rate) {
        return ITBIS_RATES.stream().anyMatch(allowedRate -> allowedRate.compareTo(rate) == 0);
    }

    /**
     * After the 30 days, the note only returns the price, without the ITBIS (Reglamento 293-11, arts. 8 and 28).
     * It is the e-CF's {@code IndicadorNotaCredito} 1. It applies to returns, discounts and cancellations.
     */
    public static boolean creditNoteExcludesItbis(LocalDate invoiceDate, LocalDate noteDate) {
        return noteDate.isAfter(invoiceDate.plusDays(CREDIT_NOTE_ITBIS_DAYS));
    }
}
