package com.sanigest.gateway.mappers.report;

import com.sanigest.contract.billing.v1.CountedAmount;
import com.sanigest.contract.billing.v1.It1Draft;
import com.sanigest.contract.billing.v1.SalesIt1Response;
import com.sanigest.contract.purchasing.v1.ItbisSplit;
import com.sanigest.contract.purchasing.v1.PurchasesIt1Response;
import com.sanigest.gateway.dtos.report.It1Body;
import com.sanigest.gateway.mappers.invoice.InvoiceRestMapper;

/** Translates the IT-1 data from Billing and Purchasing Service. */
public final class It1RestMapper {

    private It1RestMapper() {}

    public static It1Body.Sales toSales(SalesIt1Response response) {
        return new It1Body.Sales(response.getMonth(), toCounted(response.getFiscalCredit()),
            toCounted(response.getConsumer()),
            toCounted(response.getSpecialRegime()), toCounted(response.getGovernment()),
            toCounted(response.getCreditNotes()), toCounted(response.getLateCreditNotes()),
            SalesTaxReportRestMapper.paymentForms(response.getPaymentForms()),
            response.getIncomeList().stream()
                .map(incomeTotal -> new It1Body.Income(InvoiceRestMapper.incomeType(incomeTotal.getIncomeType()),
                    incomeTotal.getAmount())).toList(),
            response.getTaxed18(), response.getTaxed16(), response.getAssetSales(), response.getExempt(),
            response.getExemptByDestination(),
            response.getMostlyServices(), response.getItbis(),
            response.getItbisWithheld(), response.getDrafts(),
            response.hasDraft() ? toDraft(response.getDraft()) : null,
            response.getCarriedCredit().isEmpty() ? null : response.getCarriedCredit());
    }

    public static It1Body.Purchases toPurchases(PurchasesIt1Response response) {
        var withheldIt = response.getWithheld();
        return new It1Body.Purchases(response.getMonth(), split(response.getToCost()), split(response.getDeductible()),
            split(response.getProportional()),
            response.getLeftOut(), response.getDrafts(),
            new It1Body.Withheld(withheldIt.getIndividuals(), withheldIt.getCompaniesFull(),
                withheldIt.getCompaniesPartial(), withheldIt.getSimplified18(), withheldIt.getSimplified16(),
                withheldIt.getInformal18(), withheldIt.getInformal16()));
    }

    public static It1Body.Draft toDraft(It1Draft it1Draft) {
        return new It1Body.Draft(it1Draft.getImportItbis(), it1Draft.getImportItbisProportional(),
            it1Draft.getAdjustmentCount(),
            it1Draft.getAdjustmentAmount(), it1Draft.getCardWithheld(), it1Draft.getStateWithheld(),
            it1Draft.getCompensable(), it1Draft.getPreviousCredit(),
            it1Draft.getPaymentsOnAccount(), it1Draft.getCompensations(), it1Draft.getWithholdingPaymentsOnAccount(),
            it1Draft.getNewCredit(),
            it1Draft.getSavedAt());
    }

    public static It1Draft toProto(It1Body.Draft draft) {
        return It1Draft.newBuilder().setImportItbis(nullToEmpty(draft.importItbis()))
            .setImportItbisProportional(nullToEmpty(draft.importItbisProportional()))
            .setAdjustmentCount(draft.adjustmentCount() == null ? 0 : draft.adjustmentCount())
            .setAdjustmentAmount(nullToEmpty(draft.adjustmentAmount()))
            .setCardWithheld(nullToEmpty(draft.cardWithheld()))
            .setStateWithheld(nullToEmpty(draft.stateWithheld())).setCompensable(nullToEmpty(draft.compensable()))
            .setPreviousCredit(nullToEmpty(draft.previousCredit()))
            .setPaymentsOnAccount(nullToEmpty(draft.paymentsOnAccount()))
            .setCompensations(nullToEmpty(draft.compensations()))
            .setWithholdingPaymentsOnAccount(nullToEmpty(draft.withholdingPaymentsOnAccount()))
            .setNewCredit(nullToEmpty(draft.newCredit())).build();
    }

    private static It1Body.Counted toCounted(CountedAmount countedAmount) {
        return new It1Body.Counted(countedAmount.getCount(), countedAmount.getAmount());
    }

    private static It1Body.Split split(ItbisSplit itbisSplit) {
        return new It1Body.Split(itbisSplit.getGoods(), itbisSplit.getServices());
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
