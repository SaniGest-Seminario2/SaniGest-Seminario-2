package com.sanigest.gateway.mappers;

import com.sanigest.contract.purchasing.v1.Purchases606FileResponse;
import com.sanigest.contract.purchasing.v1.Purchases606Response;
import com.sanigest.contract.purchasing.v1.Row606;
import com.sanigest.gateway.dtos.Report606Body;

import io.grpc.Status;

/** Traduce los reportes fiscales de compras de Purchasing Service. */
public final class TaxReportRestMapper {

    private TaxReportRestMapper() {}

    public static Report606Body report606(Purchases606Response r) {
        return new Report606Body(r.getMonth(), emptyToNull(r.getTaxId()),
            r.getRowsList().stream().map(TaxReportRestMapper::row).toList(),
            new Report606Body.Totals(r.getInvoiced(), r.getItbis(), r.getItbisWithheld(), r.getIsrWithheld(),
                PurchaseRestMapper.taxes(r.getTaxes())),
            r.getExcludedList().stream().map(e -> new Report606Body.Excluded(e.getPurchaseId(), e.getNumber(),
                e.getSupplierName(), e.getDocumentDate(), e.getTotal(), domainName(e.getReason(), "EXCLUDED_606_REASON_")))
                .toList(),
            r.getDrafts(),
            r.getWithheldList().stream().map(w -> new Report606Body.Withheld(
                domainName(w.getConcept(), "WITHHOLDING_CONCEPT_"), w.getRate(), w.getBase(), w.getAmount())).toList());
    }

    public static Report606Body.File file(Purchases606FileResponse r) {
        return new Report606Body.File(r.getFileName(), r.getContent(), r.getRecords());
    }

    private static Report606Body.Row row(Row606 r) {
        return new Report606Body.Row(domainName(r.getKind(), "ROW_606_KIND_"), r.getPurchaseId(), r.getNumber(),
            r.getSupplierId(), r.getSupplierName(), emptyToNull(r.getTaxId()), r.getCostType(), r.getNcf(),
            emptyToNull(r.getModifiedNcf()), r.getDocumentDate(), emptyToNull(r.getPaidOn()), r.getServices(), r.getGoods(),
            r.getItbis(), r.getItbisWithheld(), emptyToNull(r.getIsrType()), r.getIsrWithheld(), r.getPaymentForm(),
            r.getProblemsList().stream().map(p -> domainName(p, "PROBLEM_606_")).toList(),
            PurchaseRestMapper.taxes(r.getTaxes()));
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw Status.INTERNAL.withDescription("Respuesta de Purchasing Service no reconocida").asRuntimeException();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
