package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.parseDecimal;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.formatMoney;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.orEmpty;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.toProto;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.throwIfInvalid;

import com.sanigest.billing.dtos.report.Report607;
import com.sanigest.billing.dtos.report.Report608;
import com.sanigest.billing.dtos.report.SalesIt1;
import com.sanigest.billing.entity.It1Draft;
import com.sanigest.billing.entity.embeddable.It1Entries;
import com.sanigest.billing.policy.SalesIt1Policy;
import com.sanigest.billing.utils.export.TaxReportFile;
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
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.time.YearMonth;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/** Translates the 607, the 608 and the IT-1 between the gRPC contract and the domain. Absent data is an empty string. */
@Component
public class TaxReportGrpcMapper {

    static final String INVALID_MONTH = "month: invalidMonth";
    private static final Pattern MONTH = Pattern.compile("20\\d{2}-(0[1-9]|1[0-2])");

    public long companyId(SalesTaxReportRequest request) {
        return companyId(request.getCompanyId());
    }

    public long companyId(long companyId) {
        if (companyId <= 0) throw CommonErrors.invalidCompanyId();
        return companyId;
    }

    public YearMonth parseMonth(SalesTaxReportRequest request) {
        return parseMonth(request.getMonth());
    }

    public YearMonth parseMonth(String month) {
        if (!MONTH.matcher(month).matches()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, INVALID_MONTH);
        return YearMonth.parse(month);
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public It1Entries toEntries(com.sanigest.contract.billing.v1.It1Draft it1Draft) {
        var errors = new ValidationErrors();
        var entries = new It1Entries(parseDecimal(it1Draft.getImportItbis(), "importItbis", errors),
            parseDecimal(it1Draft.getImportItbisProportional(), "importItbisProportional", errors),
            it1Draft.getAdjustmentCount(),
            parseDecimal(it1Draft.getAdjustmentAmount(), "adjustmentAmount", errors),
            parseDecimal(it1Draft.getCardWithheld(), "cardWithheld", errors),
            parseDecimal(it1Draft.getStateWithheld(), "stateWithheld", errors),
            parseDecimal(it1Draft.getCompensable(), "compensable", errors),
            parseDecimal(it1Draft.getPreviousCredit(), "previousCredit", errors),
            parseDecimal(it1Draft.getPaymentsOnAccount(), "paymentsOnAccount", errors),
            parseDecimal(it1Draft.getCompensations(), "compensations", errors),
            parseDecimal(it1Draft.getWithholdingPaymentsOnAccount(), "withholdingPaymentsOnAccount", errors),
            parseDecimal(it1Draft.getNewCredit(), "newCredit", errors));
        if (!errors.hasErrors()) SalesIt1Policy.validate(entries, errors);
        throwIfInvalid(errors);
        return entries;
    }

    public com.sanigest.contract.billing.v1.It1Draft toDraft(It1Draft draft) {
        var it1Entries = draft.getEntries();
        return com.sanigest.contract.billing.v1.It1Draft.newBuilder()
            .setImportItbis(formatMoney(it1Entries.importItbis()))
            .setImportItbisProportional(formatMoney(it1Entries.importItbisProportional()))
            .setAdjustmentCount(it1Entries.adjustmentCount())
            .setAdjustmentAmount(formatMoney(it1Entries.adjustmentAmount()))
            .setCardWithheld(formatMoney(it1Entries.cardWithheld()))
            .setStateWithheld(formatMoney(it1Entries.stateWithheld()))
            .setCompensable(formatMoney(it1Entries.compensable()))
            .setPreviousCredit(formatMoney(it1Entries.previousCredit()))
            .setPaymentsOnAccount(formatMoney(it1Entries.paymentsOnAccount()))
            .setCompensations(formatMoney(it1Entries.compensations()))
            .setWithholdingPaymentsOnAccount(formatMoney(it1Entries.withholdingPaymentsOnAccount()))
            .setNewCredit(formatMoney(it1Entries.newCredit()))
            .setSavedAt(draft.getUpdatedAt().toString()).build();
    }

    public SalesIt1Response toResponse(SalesIt1 salesIt) {
        var bases = salesIt.bases();
        var response = SalesIt1Response.newBuilder().setMonth(salesIt.month().toString())
            .setFiscalCredit(toCounted(salesIt.fiscalCredit()))
            .setConsumer(toCounted(salesIt.consumer())).setCreditNotes(toCounted(salesIt.creditNotes()))
            .setLateCreditNotes(toCounted(salesIt.lateCreditNotes())).setPaymentForms(toForms(salesIt.paymentForms()))
            .setTaxed18(formatMoney(bases.taxed18())).setTaxed16(formatMoney(bases.taxed16()))
            .setAssetSales(formatMoney(bases.assetSales()))
            .setExempt(formatMoney(bases.exempt())).setExemptByDestination(formatMoney(bases.byDestination()))
            .setSpecialRegime(toCounted(salesIt.specialRegime())).setGovernment(toCounted(salesIt.government()))
            .setMostlyServices(bases.mostlyServices()).setItbis(formatMoney(bases.itbis()))
            .setItbisWithheld(formatMoney(salesIt.itbisWithheld())).setDrafts(salesIt.drafts())
            .setCarriedCredit(salesIt.carriedCredit() == null ? "" : formatMoney(salesIt.carriedCredit()));
        salesIt.income().forEach((type, amount) -> response.addIncome(IncomeTotal.newBuilder()
            .setIncomeType(InvoiceGrpcMapper.incomeType(type)).setAmount(formatMoney(amount))));
        if (salesIt.draft() != null) response.setDraft(toDraft(salesIt.draft()));
        return response.build();
    }

    private static CountedAmount toCounted(SalesIt1.Counted counted) {
        return CountedAmount.newBuilder().setCount(counted.count()).setAmount(formatMoney(counted.amount())).build();
    }

    public Sales607Response toResponse(Report607 report) {
        var totals = report.totals();
        var consumer = report.consumer();
        var response = Sales607Response.newBuilder()
            .setMonth(report.month().toString()).setTaxId(orEmpty(report.taxId()))
            .setInvoiced(formatMoney(totals.invoiced())).setItbis(formatMoney(totals.itbis()))
            .setTaxes(InvoiceGrpcMapper.toTaxes(totals.taxes()))
            .setItbisWithheld(formatMoney(totals.withheld().itbis()))
            .setIsrWithheld(formatMoney(totals.withheld().isr()))
            .setConsumer(ConsumerSummary607.newBuilder().setCount(consumer.count())
                .setAmount(formatMoney(consumer.amount()))
                .setItbis(formatMoney(consumer.itbis())).setTaxes(InvoiceGrpcMapper.toTaxes(consumer.taxes()))
                .setPaymentForms(toForms(consumer.paymentForms())))
            .setElectronic(report.electronic()).setDrafts(report.drafts())
            .setAllItbisWithheld(formatMoney(report.withheld().itbis()))
            .setAllIsrWithheld(formatMoney(report.withheld().isr()));
        report.rows().forEach(row -> response.addRows(toRow(row)));
        return response.build();
    }

    public Voided608Response toResponse(Report608 report) {
        var response = Voided608Response.newBuilder().setMonth(report.month().toString()).setTaxId(orEmpty(report.taxId()))
            .setRecords(report.records());
        report.ranges().forEach(range -> response.addRanges(VoidedRange608.newBuilder().setId(range.id().toString())
            .setSeries(range.series()).setFrom(range.from()).setTo(range.to()).setVoidedOn(range.voidedOn().toString())
            .setDgiiType(range.type() == null ? "" : range.type().code()).setReason(range.reason())));
        return response.build();
    }

    public SalesTaxReportFileResponse toResponse(TaxReportFile file) {
        return SalesTaxReportFileResponse.newBuilder().setFileName(file.name()).setContent(file.content())
            .setRecords(file.records()).build();
    }

    private static Row607 toRow(Report607.Row reportRow) {
        var row = Row607.newBuilder()
            .setKind(toProto(Row607Kind.class, "ROW_607_KIND_", reportRow.kind()))
            .setInvoiceId(reportRow.invoiceId().toString())
            .setNumber(reportRow.number()).setCustomerId(reportRow.customerId().toString())
            .setCustomerName(reportRow.customerName())
            .setTaxId(orEmpty(reportRow.taxId())).setNcf(reportRow.ncf())
            .setModifiedNcf(orEmpty(reportRow.modifiedNcf()))
            .setIssueDate(reportRow.issueDate().toString())
            .setWithheldOn(reportRow.withheldOn() == null ? "" : reportRow.withheldOn().toString())
            .setAmount(formatMoney(reportRow.amount())).setItbis(formatMoney(reportRow.itbis()))
            .setItbisWithheld(formatMoney(reportRow.withheld().itbis()))
            .setIsrWithheld(formatMoney(reportRow.withheld().isr())).setPaymentForms(toForms(reportRow.paymentForms()))
            .setIncomeType(InvoiceGrpcMapper.incomeType(reportRow.incomeType()))
            .setTaxes(InvoiceGrpcMapper.toTaxes(reportRow.taxes()));
        reportRow.problems().forEach(problem -> row.addProblems(toProto(Problem607.class, "PROBLEM_607_", problem)));
        return row.build();
    }

    private static PaymentForms607 toForms(Report607.PaymentForms paymentForms) {
        return PaymentForms607.newBuilder().setCash(formatMoney(paymentForms.cash()))
            .setTransfer(formatMoney(paymentForms.transfer())).setCard(formatMoney(paymentForms.card()))
            .setCredit(formatMoney(paymentForms.credit())).build();
    }
}
