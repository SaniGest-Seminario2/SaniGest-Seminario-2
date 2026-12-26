package com.sanigest.billing.mappers;

import static com.sanigest.billing.mappers.InvoiceGrpcMapper.money;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.orEmpty;
import static com.sanigest.billing.mappers.InvoiceGrpcMapper.proto;

import com.sanigest.billing.dtos.Report607;
import com.sanigest.billing.dtos.Report608;
import com.sanigest.billing.policy.TaxReportFile;
import com.sanigest.contract.billing.v1.ConsumerSummary607;
import com.sanigest.contract.billing.v1.PaymentForms607;
import com.sanigest.contract.billing.v1.Problem607;
import com.sanigest.contract.billing.v1.Row607;
import com.sanigest.contract.billing.v1.Row607Kind;
import com.sanigest.contract.billing.v1.Sales607Response;
import com.sanigest.contract.billing.v1.SalesTaxReportFileResponse;
import com.sanigest.contract.billing.v1.SalesTaxReportRequest;
import com.sanigest.contract.billing.v1.Voided608Response;
import com.sanigest.contract.billing.v1.VoidedRange608;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.YearMonth;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/** Traduce el 607 y el 608 entre el contrato gRPC y el dominio. Un dato ausente es una cadena vacía. */
@Component
public class TaxReportGrpcMapper {

    static final String INVALID_MONTH = "month: Debe ser un mes AAAA-MM";
    private static final Pattern MONTH = Pattern.compile("20\\d{2}-(0[1-9]|1[0-2])");

    public long companyId(SalesTaxReportRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        return request.getCompanyId();
    }

    public YearMonth month(SalesTaxReportRequest request) {
        if (!MONTH.matcher(request.getMonth()).matches()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, INVALID_MONTH);
        }
        return YearMonth.parse(request.getMonth());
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
