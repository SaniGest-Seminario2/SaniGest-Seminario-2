package com.sanigest.gateway.mappers;

import com.sanigest.contract.billing.v1.CountedAmount;
import com.sanigest.contract.billing.v1.It1Draft;
import com.sanigest.contract.billing.v1.SalesIt1Response;
import com.sanigest.contract.purchasing.v1.ItbisSplit;
import com.sanigest.contract.purchasing.v1.PurchasesIt1Response;
import com.sanigest.gateway.dtos.It1Body;

/** Translates the IT-1 data from Billing and Purchasing Service. */
public final class It1RestMapper {

    private It1RestMapper() {}

    public static It1Body.Sales sales(SalesIt1Response r) {
        return new It1Body.Sales(r.getMonth(), counted(r.getFiscalCredit()), counted(r.getConsumer()),
            counted(r.getSpecialRegime()), counted(r.getGovernment()),
            counted(r.getCreditNotes()), counted(r.getLateCreditNotes()),
            SalesTaxReportRestMapper.paymentForms(r.getPaymentForms()),
            r.getIncomeList().stream()
                .map(i -> new It1Body.Income(InvoiceRestMapper.incomeType(i.getIncomeType()), i.getAmount())).toList(),
            r.getTaxed18(), r.getTaxed16(), r.getAssetSales(), r.getExempt(), r.getExemptByDestination(),
            r.getMostlyServices(), r.getItbis(),
            r.getItbisWithheld(), r.getDrafts(), r.hasDraft() ? draft(r.getDraft()) : null,
            r.getCarriedCredit().isEmpty() ? null : r.getCarriedCredit());
    }

    public static It1Body.Purchases purchases(PurchasesIt1Response r) {
        var w = r.getWithheld();
        return new It1Body.Purchases(r.getMonth(), split(r.getToCost()), split(r.getDeductible()), split(r.getProportional()),
            r.getLeftOut(), r.getDrafts(), new It1Body.Withheld(w.getIndividuals(), w.getCompaniesFull(),
                w.getCompaniesPartial(), w.getSimplified18(), w.getSimplified16(), w.getInformal18(), w.getInformal16()));
    }

    public static It1Body.Draft draft(It1Draft d) {
        return new It1Body.Draft(d.getImportItbis(), d.getImportItbisProportional(), d.getAdjustmentCount(),
            d.getAdjustmentAmount(), d.getCardWithheld(), d.getStateWithheld(), d.getCompensable(), d.getPreviousCredit(),
            d.getPaymentsOnAccount(), d.getCompensations(), d.getWithholdingPaymentsOnAccount(), d.getNewCredit(),
            d.getSavedAt());
    }

    public static It1Draft toProto(It1Body.Draft d) {
        return It1Draft.newBuilder().setImportItbis(text(d.importItbis()))
            .setImportItbisProportional(text(d.importItbisProportional()))
            .setAdjustmentCount(d.adjustmentCount() == null ? 0 : d.adjustmentCount())
            .setAdjustmentAmount(text(d.adjustmentAmount())).setCardWithheld(text(d.cardWithheld()))
            .setStateWithheld(text(d.stateWithheld())).setCompensable(text(d.compensable()))
            .setPreviousCredit(text(d.previousCredit())).setPaymentsOnAccount(text(d.paymentsOnAccount()))
            .setCompensations(text(d.compensations()))
            .setWithholdingPaymentsOnAccount(text(d.withholdingPaymentsOnAccount())).setNewCredit(text(d.newCredit())).build();
    }

    private static It1Body.Counted counted(CountedAmount c) {
        return new It1Body.Counted(c.getCount(), c.getAmount());
    }

    private static It1Body.Split split(ItbisSplit s) {
        return new It1Body.Split(s.getGoods(), s.getServices());
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}
