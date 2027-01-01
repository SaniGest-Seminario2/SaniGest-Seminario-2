package com.sanigest.gateway.mappers.report;

import com.sanigest.contract.billing.v1.PaymentForms607;
import com.sanigest.contract.billing.v1.Row607;
import com.sanigest.contract.billing.v1.Sales607Response;
import com.sanigest.contract.billing.v1.SalesTaxReportFileResponse;
import com.sanigest.contract.billing.v1.Voided608Response;
import com.sanigest.gateway.dtos.report.Report607Body;
import com.sanigest.gateway.dtos.report.Report608Body;
import com.sanigest.gateway.dtos.report.TaxReportFileBody;
import com.sanigest.gateway.mappers.invoice.InvoiceRestMapper;

import io.grpc.Status;

/** Translates Billing Service's sales tax reports. */
public final class SalesTaxReportRestMapper {

    private SalesTaxReportRestMapper() {}

    public static Report607Body toReport607(Sales607Response response) {
        var consumer = response.getConsumer();
        return new Report607Body(response.getMonth(), emptyToNull(response.getTaxId()),
            response.getRowsList().stream().map(SalesTaxReportRestMapper::toRow).toList(),
            new Report607Body.Totals(response.getInvoiced(), response.getItbis(), response.getItbisWithheld(),
                response.getIsrWithheld(),
                InvoiceRestMapper.toTaxes(response.getTaxes())),
            new Report607Body.Consumer(consumer.getCount(), consumer.getAmount(), consumer.getItbis(),
                paymentForms(consumer.getPaymentForms()), InvoiceRestMapper.toTaxes(consumer.getTaxes())),
            response.getElectronic(), response.getDrafts(),
            new Report607Body.Withheld(response.getAllItbisWithheld(), response.getAllIsrWithheld()));
    }

    public static Report608Body toReport608(Voided608Response response) {
        return new Report608Body(response.getMonth(), emptyToNull(response.getTaxId()),
            response.getRangesList().stream()
            .map(voidedRange -> new Report608Body.Range(voidedRange.getId(), voidedRange.getSeries(),
                voidedRange.getFrom(), voidedRange.getTo(), voidedRange.getVoidedOn(),
                emptyToNull(voidedRange.getDgiiType()), voidedRange.getReason())).toList(), response.getRecords());
    }

    public static TaxReportFileBody toFile(SalesTaxReportFileResponse response) {
        return new TaxReportFileBody(response.getFileName(), response.getContent(), response.getRecords());
    }

    private static Report607Body.Row toRow(Row607 row) {
        return new Report607Body.Row(domainName(row.getKind(), "ROW_607_KIND_"), row.getInvoiceId(), row.getNumber(),
            row.getCustomerId(), row.getCustomerName(), emptyToNull(row.getTaxId()), row.getNcf(),
            emptyToNull(row.getModifiedNcf()),
            row.getIssueDate(), emptyToNull(row.getWithheldOn()), row.getAmount(), row.getItbis(),
            row.getItbisWithheld(),
            row.getIsrWithheld(), paymentForms(row.getPaymentForms()),
            row.getProblemsList().stream().map(problem -> domainName(problem, "PROBLEM_607_")).toList(),
            InvoiceRestMapper.incomeType(row.getIncomeType()), InvoiceRestMapper.toTaxes(row.getTaxes()));
    }

    static Report607Body.PaymentForms paymentForms(PaymentForms607 paymentForms) {
        return new Report607Body.PaymentForms(paymentForms.getCash(), paymentForms.getTransfer(),
            paymentForms.getCard(), paymentForms.getCredit());
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw Status.INTERNAL.withDescription("Unrecognized response from Billing Service").asRuntimeException();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
