package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * El 606 de un mes ({@code /companies/{companyId}/reports/606}). Dinero como texto decimal; lo que falta es {@code null}.
 * {@code taxId} es el de la empresa.
 */
public record Report606Body(String month, String taxId, List<Row> rows, Totals totals, List<Excluded> excluded, int drafts,
    List<Withheld> withheld) {

    /** Los códigos ({@code costType}, {@code isrType}, {@code paymentForm}) son los de la DGII. */
    public record Row(String kind, String purchaseId, String number, String supplierId, String supplierName, String taxId,
        String costType, String ncf, String modifiedNcf, String documentDate, String paidOn, String services, String goods,
        String itbis, String itbisWithheld, String isrType, String isrWithheld, String paymentForm,
        List<String> problems, PurchaseTaxesBody taxes) {}

    public record Totals(String invoiced, String itbis, String itbisWithheld, String isrWithheld,
        PurchaseTaxesBody taxes) {}

    public record Excluded(String purchaseId, String number, String supplierName, String documentDate, String total,
        String reason) {}

    public record Withheld(String concept, String rate, String base, String amount) {}

    public record File(String fileName, String content, int records) {}

    /** Sin documentos fiscales ni importes. */
    @Override
    public String toString() {
        return "Report606Body[month=" + month + ", rows=" + rows.size() + "]";
    }
}
