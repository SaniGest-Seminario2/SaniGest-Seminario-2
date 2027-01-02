package com.sanigest.gateway.mappers.report;

import com.sanigest.contract.purchasing.v1.Purchases606FileResponse;
import com.sanigest.contract.purchasing.v1.Purchases606Response;
import com.sanigest.contract.purchasing.v1.Row606;
import com.sanigest.gateway.dtos.report.Report606Body;
import com.sanigest.gateway.mappers.purchase.PurchaseRestMapper;

import io.grpc.Status;

/** Translates Purchasing Service's purchase tax reports. */
public final class TaxReportRestMapper {

    private TaxReportRestMapper() {}

    public static Report606Body toReport606(Purchases606Response response) {
        return new Report606Body(response.getMonth(), emptyToNull(response.getTaxId()),
            response.getRowsList().stream().map(TaxReportRestMapper::toRow).toList(),
            new Report606Body.Totals(response.getInvoiced(), response.getItbis(), response.getItbisWithheld(),
                response.getIsrWithheld(),
                PurchaseRestMapper.toTaxes(response.getTaxes())),
            response.getExcludedList().stream()
            .map(excluded -> new Report606Body.Excluded(excluded.getPurchaseId(), excluded.getNumber(),
                excluded.getSupplierName(), excluded.getDocumentDate(), excluded.getTotal(),
                domainName(excluded.getReason(), "EXCLUDED_606_REASON_")))
                .toList(),
            response.getDrafts(),
            response.getWithheldList().stream().map(withheldTotal -> new Report606Body.Withheld(
                domainName(withheldTotal.getConcept(), "WITHHOLDING_CONCEPT_"), withheldTotal.getRate(),
                withheldTotal.getBase(), withheldTotal.getAmount())).toList());
    }

    public static Report606Body.File toFile(Purchases606FileResponse response) {
        return new Report606Body.File(response.getFileName(), response.getContent(), response.getRecords());
    }

    private static Report606Body.Row toRow(Row606 row) {
        return new Report606Body.Row(domainName(row.getKind(), "ROW_606_KIND_"), row.getPurchaseId(), row.getNumber(),
            row.getSupplierId(), row.getSupplierName(), emptyToNull(row.getTaxId()), row.getCostType(), row.getNcf(),
            emptyToNull(row.getModifiedNcf()), row.getDocumentDate(), emptyToNull(row.getPaidOn()), row.getServices(),
            row.getGoods(),
            row.getItbis(), row.getItbisWithheld(), emptyToNull(row.getIsrType()), row.getIsrWithheld(),
            row.getPaymentForm(),
            row.getProblemsList().stream().map(problem -> domainName(problem, "PROBLEM_606_")).toList(),
            PurchaseRestMapper.toTaxes(row.getTaxes()));
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw Status.INTERNAL.withDescription("Unrecognized response from Purchasing Service").asRuntimeException();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
