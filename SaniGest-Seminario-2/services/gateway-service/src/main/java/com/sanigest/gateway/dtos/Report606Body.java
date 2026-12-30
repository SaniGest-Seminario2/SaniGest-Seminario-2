package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * A month's 606 ({@code /companies/{companyId}/reports/606}). Money as decimal text; what is missing is {@code null}.
 * {@code taxId} is the company's.
 */
public record Report606Body(String month, String taxId, List<Row> rows, Totals totals, List<Excluded> excluded, int drafts,
    List<Withheld> withheld) {

    /** The codes ({@code costType}, {@code isrType}, {@code paymentForm}) are the DGII's. */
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

    /** No fiscal documents or amounts. */
    @Override
    public String toString() {
        return "Report606Body[month=" + month + ", rows=" + rows.size() + "]";
    }
}
