package com.sanigest.gateway.mappers;

import com.sanigest.contract.billing.v1.PaymentForms607;
import com.sanigest.contract.billing.v1.Row607;
import com.sanigest.contract.billing.v1.Sales607Response;
import com.sanigest.contract.billing.v1.SalesTaxReportFileResponse;
import com.sanigest.contract.billing.v1.Voided608Response;
import com.sanigest.gateway.dtos.Report607Body;
import com.sanigest.gateway.dtos.Report608Body;
import com.sanigest.gateway.dtos.TaxReportFileBody;

import io.grpc.Status;

/** Traduce los reportes fiscales de ventas de Billing Service. */
public final class SalesTaxReportRestMapper {

    private SalesTaxReportRestMapper() {}

    public static Report607Body report607(Sales607Response r) {
        var consumer = r.getConsumer();
        return new Report607Body(r.getMonth(), emptyToNull(r.getTaxId()),
            r.getRowsList().stream().map(SalesTaxReportRestMapper::row).toList(),
            new Report607Body.Totals(r.getInvoiced(), r.getItbis(), r.getItbisWithheld(), r.getIsrWithheld(),
                InvoiceRestMapper.taxes(r.getTaxes())),
            new Report607Body.Consumer(consumer.getCount(), consumer.getAmount(), consumer.getItbis(),
                paymentForms(consumer.getPaymentForms()), InvoiceRestMapper.taxes(consumer.getTaxes())),
            r.getElectronic(), r.getDrafts(), new Report607Body.Withheld(r.getAllItbisWithheld(), r.getAllIsrWithheld()));
    }

    public static Report608Body report608(Voided608Response r) {
        return new Report608Body(r.getMonth(), emptyToNull(r.getTaxId()), r.getRangesList().stream()
            .map(v -> new Report608Body.Range(v.getId(), v.getSeries(), v.getFrom(), v.getTo(), v.getVoidedOn(),
                emptyToNull(v.getDgiiType()), v.getReason())).toList(), r.getRecords());
    }

    public static TaxReportFileBody file(SalesTaxReportFileResponse r) {
        return new TaxReportFileBody(r.getFileName(), r.getContent(), r.getRecords());
    }

    private static Report607Body.Row row(Row607 r) {
        return new Report607Body.Row(domainName(r.getKind(), "ROW_607_KIND_"), r.getInvoiceId(), r.getNumber(),
            r.getCustomerId(), r.getCustomerName(), emptyToNull(r.getTaxId()), r.getNcf(), emptyToNull(r.getModifiedNcf()),
            r.getIssueDate(), emptyToNull(r.getWithheldOn()), r.getAmount(), r.getItbis(), r.getItbisWithheld(),
            r.getIsrWithheld(), paymentForms(r.getPaymentForms()),
            r.getProblemsList().stream().map(p -> domainName(p, "PROBLEM_607_")).toList(),
            InvoiceRestMapper.incomeType(r.getIncomeType()), InvoiceRestMapper.taxes(r.getTaxes()));
    }

    private static Report607Body.PaymentForms paymentForms(PaymentForms607 f) {
        return new Report607Body.PaymentForms(f.getCash(), f.getTransfer(), f.getCard(), f.getCredit());
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw Status.INTERNAL.withDescription("Respuesta de Billing Service no reconocida").asRuntimeException();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
