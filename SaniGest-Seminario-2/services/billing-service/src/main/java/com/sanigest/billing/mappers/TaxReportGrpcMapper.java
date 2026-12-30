package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.decimal;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.money;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.orEmpty;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.proto;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.throwIfInvalid;

import com.sanigest.billing.dtos.Report607;
import com.sanigest.billing.dtos.Report608;
import com.sanigest.billing.dtos.SalesIt1;
import com.sanigest.billing.entity.It1Draft;
import com.sanigest.billing.entity.It1Entries;
import com.sanigest.billing.policy.SalesIt1Policy;
import com.sanigest.billing.policy.TaxReportFile;
import com.sanigest.contract.billing.v1.ConsumerSummary607;
import com.sanigest.contract.billing.v1.CountedAmount;
import com.sanigest.contract.billing.v1.IncomeTotal;
import com.sanigest.contract.billing.v1.PaymentForms607;
import com.sanigest.contract.billing.v1.Problem607;
import com.sanigest.contract.billing.v1.Row607;
import com.sanigest.contract.billing.v1.Row607Kind;
import com.sanigest.contract.billing.v1.Sales607Response;
import com.sanigest.contract.billing.v1.SalesIt1Response;
import com.sanigest.contract.billing.v1.SalesTaxReportFileResponse;
import com.sanigest.contract.billing.v1.SalesTaxReportRequest;
import com.sanigest.contract.billing.v1.Voided608Response;
import com.sanigest.contract.billing.v1.VoidedRange608;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.time.YearMonth;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/** Translates the 607, the 608 and the IT-1 between the gRPC contract and the domain. Absent data is an empty string. */
@Component
public class TaxReportGrpcMapper {

    static final String INVALID_MONTH = "month: Debe ser un mes AAAA-MM";
    private static final Pattern MONTH = Pattern.compile("20\\d{2}-(0[1-9]|1[0-2])");

    public long companyId(SalesTaxReportRequest request) {
        return companyId(request.getCompanyId());
    }

    public long companyId(long companyId) {
        if (companyId <= 0) throw CommonErrors.invalidCompanyId();
        return companyId;
    }

    public YearMonth month(SalesTaxReportRequest request) {
        return month(request.getMonth());
    }

    public YearMonth month(String month) {
        if (!MONTH.matcher(month).matches()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, INVALID_MONTH);
        return YearMonth.parse(month);
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public It1Entries toEntries(com.sanigest.contract.billing.v1.It1Draft d) {
        var errors = new ValidationErrors();
        var entries = new It1Entries(decimal(d.getImportItbis(), "importItbis", errors),
            decimal(d.getImportItbisProportional(), "importItbisProportional", errors), d.getAdjustmentCount(),
            decimal(d.getAdjustmentAmount(), "adjustmentAmount", errors), decimal(d.getCardWithheld(), "cardWithheld", errors),
            decimal(d.getStateWithheld(), "stateWithheld", errors), decimal(d.getCompensable(), "compensable", errors),
            decimal(d.getPreviousCredit(), "previousCredit", errors),
            decimal(d.getPaymentsOnAccount(), "paymentsOnAccount", errors),
            decimal(d.getCompensations(), "compensations", errors),
            decimal(d.getWithholdingPaymentsOnAccount(), "withholdingPaymentsOnAccount", errors),
            decimal(d.getNewCredit(), "newCredit", errors));
        if (!errors.hasErrors()) SalesIt1Policy.validate(entries, errors);
        throwIfInvalid(errors);
        return entries;
    }

    public com.sanigest.contract.billing.v1.It1Draft toDraft(It1Draft draft) {
        var e = draft.getEntries();
        return com.sanigest.contract.billing.v1.It1Draft.newBuilder().setImportItbis(money(e.importItbis()))
            .setImportItbisProportional(money(e.importItbisProportional())).setAdjustmentCount(e.adjustmentCount())
            .setAdjustmentAmount(money(e.adjustmentAmount())).setCardWithheld(money(e.cardWithheld()))
            .setStateWithheld(money(e.stateWithheld())).setCompensable(money(e.compensable()))
            .setPreviousCredit(money(e.previousCredit())).setPaymentsOnAccount(money(e.paymentsOnAccount()))
            .setCompensations(money(e.compensations()))
            .setWithholdingPaymentsOnAccount(money(e.withholdingPaymentsOnAccount())).setNewCredit(money(e.newCredit()))
            .setSavedAt(draft.getUpdatedAt().toString()).build();
    }

    public SalesIt1Response toResponse(SalesIt1 s) {
        var bases = s.bases();
        var response = SalesIt1Response.newBuilder().setMonth(s.month().toString()).setFiscalCredit(counted(s.fiscalCredit()))
            .setConsumer(counted(s.consumer())).setCreditNotes(counted(s.creditNotes()))
            .setLateCreditNotes(counted(s.lateCreditNotes())).setPaymentForms(toForms(s.paymentForms()))
            .setTaxed18(money(bases.taxed18())).setTaxed16(money(bases.taxed16())).setAssetSales(money(bases.assetSales()))
            .setExempt(money(bases.exempt())).setExemptByDestination(money(bases.byDestination()))
            .setSpecialRegime(counted(s.specialRegime())).setGovernment(counted(s.government()))
            .setMostlyServices(bases.mostlyServices()).setItbis(money(bases.itbis()))
            .setItbisWithheld(money(s.itbisWithheld())).setDrafts(s.drafts())
            .setCarriedCredit(s.carriedCredit() == null ? "" : money(s.carriedCredit()));
        s.income().forEach((type, amount) -> response.addIncome(IncomeTotal.newBuilder()
            .setIncomeType(InvoiceGrpcMapper.incomeType(type)).setAmount(money(amount))));
        if (s.draft() != null) response.setDraft(toDraft(s.draft()));
        return response.build();
    }

    private static CountedAmount counted(SalesIt1.Counted c) {
        return CountedAmount.newBuilder().setCount(c.count()).setAmount(money(c.amount())).build();
    }

    public Sales607Response toResponse(Report607 report) {
        var totals = report.totals();
        var consumer = report.consumer();
        var response = Sales607Response.newBuilder()
            .setMonth(report.month().toString()).setTaxId(orEmpty(report.taxId()))
            .setInvoiced(money(totals.invoiced())).setItbis(money(totals.itbis())).setTaxes(InvoiceGrpcMapper.taxes(totals.taxes()))
            .setItbisWithheld(money(totals.withheld().itbis())).setIsrWithheld(money(totals.withheld().isr()))
            .setConsumer(ConsumerSummary607.newBuilder().setCount(consumer.count()).setAmount(money(consumer.amount()))
                .setItbis(money(consumer.itbis())).setTaxes(InvoiceGrpcMapper.taxes(consumer.taxes()))
                .setPaymentForms(toForms(consumer.paymentForms())))
            .setElectronic(report.electronic()).setDrafts(report.drafts())
            .setAllItbisWithheld(money(report.withheld().itbis())).setAllIsrWithheld(money(report.withheld().isr()));
        report.rows().forEach(r -> response.addRows(toRow(r)));
        return response.build();
    }

    public Voided608Response toResponse(Report608 report) {
        var response = Voided608Response.newBuilder().setMonth(report.month().toString()).setTaxId(orEmpty(report.taxId()))
            .setRecords(report.records());
        report.ranges().forEach(r -> response.addRanges(VoidedRange608.newBuilder().setId(r.id().toString())
            .setSeries(r.series()).setFrom(r.from()).setTo(r.to()).setVoidedOn(r.voidedOn().toString())
            .setDgiiType(r.type() == null ? "" : r.type().code()).setReason(r.reason())));
        return response.build();
    }

    public SalesTaxReportFileResponse toResponse(TaxReportFile file) {
        return SalesTaxReportFileResponse.newBuilder().setFileName(file.name()).setContent(file.content())
            .setRecords(file.records()).build();
    }

    private static Row607 toRow(Report607.Row r) {
        var row = Row607.newBuilder()
            .setKind(proto(Row607Kind.class, "ROW_607_KIND_", r.kind())).setInvoiceId(r.invoiceId().toString())
            .setNumber(r.number()).setCustomerId(r.customerId().toString()).setCustomerName(r.customerName())
            .setTaxId(orEmpty(r.taxId())).setNcf(r.ncf()).setModifiedNcf(orEmpty(r.modifiedNcf()))
            .setIssueDate(r.issueDate().toString()).setWithheldOn(r.withheldOn() == null ? "" : r.withheldOn().toString())
            .setAmount(money(r.amount())).setItbis(money(r.itbis())).setItbisWithheld(money(r.withheld().itbis()))
            .setIsrWithheld(money(r.withheld().isr())).setPaymentForms(toForms(r.paymentForms()))
            .setIncomeType(InvoiceGrpcMapper.incomeType(r.incomeType())).setTaxes(InvoiceGrpcMapper.taxes(r.taxes()));
        r.problems().forEach(p -> row.addProblems(proto(Problem607.class, "PROBLEM_607_", p)));
        return row.build();
    }

    private static PaymentForms607 toForms(Report607.PaymentForms f) {
        return PaymentForms607.newBuilder().setCash(money(f.cash())).setTransfer(money(f.transfer())).setCard(money(f.card()))
            .setCredit(money(f.credit())).build();
    }
}
