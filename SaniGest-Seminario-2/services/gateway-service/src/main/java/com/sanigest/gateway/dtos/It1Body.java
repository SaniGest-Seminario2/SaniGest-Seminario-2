package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * Lo que el borrador del IT-1 toma de cada servicio ({@code /companies/{companyId}/reports/it1}). Dinero como texto decimal; lo que
 * falta es {@code null}. Las casillas las calcula el frontend (docs/tax-report-it1.md).
 */
public final class It1Body {

    private It1Body() {}

    public record Counted(int count, String amount) {}

    public record Income(String incomeType, String amount) {}

    public record Sales(String month, Counted fiscalCredit, Counted consumer, Counted specialRegime,
        Counted government, Counted creditNotes, Counted lateCreditNotes,
        Report607Body.PaymentForms paymentForms, List<Income> income, String taxed18, String taxed16, String assetSales,
        String exempt, String exemptByDestination, boolean mostlyServices, String itbis, String itbisWithheld, int drafts, Draft draft,
        String carriedCredit) {

        /** Sin importes. */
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

        /** Sin importes. */
        @Override
        public String toString() {
            return "Purchases[month=" + month + "]";
        }
    }

    /** Lo escrito a mano. Al guardar, lo ausente es cero y {@code savedAt} se ignora. */
    public record Draft(String importItbis, String importItbisProportional, Integer adjustmentCount, String adjustmentAmount,
        String cardWithheld, String stateWithheld, String compensable, String previousCredit, String paymentsOnAccount,
        String compensations, String withholdingPaymentsOnAccount, String newCredit, String savedAt) {

        /** Sin importes. */
        @Override
        public String toString() {
            return "Draft[savedAt=" + savedAt + "]";
        }
    }
}
