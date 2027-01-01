package com.sanigest.billing.dtos.report;

import com.sanigest.billing.entity.It1Draft;
import com.sanigest.billing.enums.type.IncomeType;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Map;

/**
 * What a month's IT-1 takes from the sales, e-CFs included. Bases before taxes, minus credit notes up to 30 days old.
 *
 * @param creditNotes     all of the month's
 * @param lateCreditNotes those more than 30 days old: the IT-1 adds them back
 * @param paymentForms    sales with taxes, without subtracting notes
 * @param draft           {@code null} if it has not been saved
 * @param carriedCredit   credit balance from the previous month's draft; {@code null} if there is none
 */
public record SalesIt1(YearMonth month, Counted fiscalCredit, Counted consumer, Counted specialRegime, Counted government,
    Counted creditNotes, Counted lateCreditNotes, Report607.PaymentForms paymentForms, Map<IncomeType, BigDecimal> income, Bases bases, BigDecimal itbisWithheld, int drafts,
    It1Draft draft, BigDecimal carriedCredit) {

    public record Counted(int count, BigDecimal amount) {

        public static final Counted NONE = new Counted(0, BigDecimal.ZERO);

        public Counted plus(Counted other) {
            return new Counted(count + other.count, amount.add(other.amount));
        }
    }

    /**
     * {@code taxed18} does not include {@code assetSales}, the depreciable assets sold at 18%. {@code byDestination}: taxed items
     * sold without ITBIS to a special regime; not in {@code exempt}.
     */
    public record Bases(BigDecimal taxed18, BigDecimal taxed16, BigDecimal assetSales, BigDecimal exempt,
        BigDecimal byDestination, boolean mostlyServices, BigDecimal itbis) {}

    /** No amounts. */
    @Override
    public String toString() {
        return "SalesIt1[month=" + month + "]";
    }
}
