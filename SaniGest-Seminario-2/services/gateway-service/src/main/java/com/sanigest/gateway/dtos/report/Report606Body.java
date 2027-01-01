package com.sanigest.gateway.dtos.report;

import com.sanigest.contract.purchasing.v1.Excluded606Reason;
import com.sanigest.contract.purchasing.v1.Problem606;
import com.sanigest.contract.purchasing.v1.Row606Kind;
import com.sanigest.contract.purchasing.v1.WithholdingConcept;
import com.sanigest.gateway.dtos.purchase.PurchaseTaxesBody;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * A month's 606 ({@code /companies/{companyId}/reports/606}). Money as decimal text; what is missing is {@code null}.
 * {@code taxId} is the company's.
 */
public record Report606Body(
    String month,
    @Nullable String taxId,
    List<Row> rows,
    Totals totals,
    List<Excluded> excluded,
    int drafts,
    List<Withheld> withheld
) {

    /** The codes ({@code costType}, {@code isrType}, {@code paymentForm}) are the DGII's. */
    public record Row(
        @AllowedValues(of = Row606Kind.class) String kind,
        String purchaseId,
        String number,
        String supplierId,
        String supplierName,
        @Nullable String taxId,
        String costType,
        String ncf,
        @Nullable String modifiedNcf,
        String documentDate,
        @Nullable String paidOn,
        String services,
        String goods,
        String itbis,
        String itbisWithheld,
        @Nullable String isrType,
        String isrWithheld,
        String paymentForm,
        @AllowedValues(of = Problem606.class) List<String> problems,
        PurchaseTaxesBody taxes
    ) {}

    public record Totals(String invoiced, String itbis, String itbisWithheld, String isrWithheld,
        PurchaseTaxesBody taxes) {}

    public record Excluded(String purchaseId, String number, String supplierName, String documentDate, String total,
        @AllowedValues(of = Excluded606Reason.class) String reason) {}

    public record Withheld(
        @AllowedValues(of = WithholdingConcept.class) String concept,
        String rate,
        String base,
        String amount
    ) {}

    public record File(String fileName, String content, int records) {}

    /** No fiscal documents or amounts. */
    @Override
    public String toString() {
        return "Report606Body[month=" + month + ", rows=" + rows.size() + "]";
    }
}
