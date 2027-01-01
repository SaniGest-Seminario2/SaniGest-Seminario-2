package com.sanigest.gateway.dtos.report;

import com.sanigest.contract.billing.v1.IncomeType;
import com.sanigest.contract.billing.v1.Problem607;
import com.sanigest.contract.billing.v1.Row607Kind;
import com.sanigest.gateway.dtos.sale.SaleTaxesBody;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * A month's 607 ({@code /companies/{companyId}/reports/607}). Money as decimal text; what is missing is {@code null}.
 * {@code taxId} is the company's and {@code withheld}, everything customers withheld, in e-CFs too.
 */
public record Report607Body(
    String month,
    @Nullable String taxId,
    List<Row> rows,
    Totals totals,
    Consumer consumer,
    int electronic,
    int drafts,
    Withheld withheld
) {

    public record PaymentForms(String cash, String transfer, String card, String credit) {}

    public record Row(
        @AllowedValues(of = Row607Kind.class) String kind,
        String invoiceId,
        String number,
        String customerId,
        String customerName,
        @Nullable String taxId,
        String ncf,
        @Nullable String modifiedNcf,
        String issueDate,
        @Nullable String withheldOn,
        String amount,
        String itbis,
        String itbisWithheld,
        String isrWithheld,
        PaymentForms paymentForms,
        @AllowedValues(of = Problem607.class) List<String> problems,
        @AllowedValues(of = IncomeType.class) String incomeType,
        SaleTaxesBody taxes
    ) {}

    public record Totals(String invoiced, String itbis, String itbisWithheld, String isrWithheld, SaleTaxesBody taxes) {}

    /** Consumer invoices below RD$250,000: they are reported as totals. */
    public record Consumer(int count, String amount, String itbis, PaymentForms paymentForms, SaleTaxesBody taxes) {}

    public record Withheld(String itbis, String isr) {}

    /** No fiscal documents or amounts. */
    @Override
    public String toString() {
        return "Report607Body[month=" + month + ", rows=" + rows.size() + "]";
    }
}
