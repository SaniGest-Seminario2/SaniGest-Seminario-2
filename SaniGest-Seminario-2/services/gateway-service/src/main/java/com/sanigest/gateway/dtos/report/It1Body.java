package com.sanigest.gateway.dtos.report;

import com.sanigest.contract.billing.v1.IncomeType;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * What the IT-1 draft takes from each service ({@code /companies/{companyId}/reports/it1}). Money as decimal text; what is missing
 * is {@code null}. The frontend calculates the boxes (docs/tax-report-it1.md).
 */
public final class It1Body {

    private It1Body() {}

    public record Counted(int count, String amount) {}

    public record Income(@AllowedValues(of = IncomeType.class) String incomeType, String amount) {}

    public record Sales(
        String month,
        Counted fiscalCredit,
        Counted consumer,
        Counted specialRegime,
        Counted government,
        Counted creditNotes,
        Counted lateCreditNotes,
        Report607Body.PaymentForms paymentForms,
        List<Income> income,
        String taxed18,
        String taxed16,
        String assetSales,
        String exempt,
        String exemptByDestination,
        boolean mostlyServices,
        String itbis,
        String itbisWithheld,
        int drafts,
        @Nullable Draft draft,
        @Nullable String carriedCredit
    ) {

        /** No amounts. */
        @Override
        public String toString() {
            return "Sales[month=" + month + "]";
        }
    }

    public record Split(String goods, String services) {}

    public record Withheld(String individuals, String companiesFull, String companiesPartial, String simplified18,
        String simplified16, String informal18, String informal16) {}

    public record Purchases(String month, Split toCost, Split deductible, Split proportional, String leftOut, int drafts,
        Withheld withheld) {

        /** No amounts. */
        @Override
        public String toString() {
            return "Purchases[month=" + month + "]";
        }
    }

    /** What was entered by hand. When saving, what is absent is zero and {@code savedAt} is ignored. */
    public record Draft(String importItbis, String importItbisProportional, Integer adjustmentCount, String adjustmentAmount,
        String cardWithheld, String stateWithheld, String compensable, String previousCredit, String paymentsOnAccount,
        String compensations, String withholdingPaymentsOnAccount, String newCredit, String savedAt) {

        /** No amounts. */
        @Override
        public String toString() {
            return "Draft[savedAt=" + savedAt + "]";
        }
    }
}
