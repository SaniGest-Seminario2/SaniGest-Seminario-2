package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * El 607 de un mes ({@code /companies/{companyId}/reports/607}). Dinero como texto decimal; lo que falta es {@code null}.
 * {@code taxId} es el de la empresa y {@code withheld}, todo lo que retuvieron los clientes, también en e-CF.
 */
public record Report607Body(String month, String taxId, List<Row> rows, Totals totals, Consumer consumer, int electronic,
    int drafts, Withheld withheld) {

    public record PaymentForms(String cash, String transfer, String card, String credit) {}

    public record Row(String kind, String invoiceId, String number, String customerId, String customerName, String taxId,
        String ncf, String modifiedNcf, String issueDate, String withheldOn, String amount, String itbis, String itbisWithheld,
        String isrWithheld, PaymentForms paymentForms, List<String> problems, String incomeType, SaleTaxesBody taxes) {}

    public record Totals(String invoiced, String itbis, String itbisWithheld, String isrWithheld, SaleTaxesBody taxes) {}

    /** Facturas de consumo menores de RD$250,000: se declaran como totales. */
    public record Consumer(int count, String amount, String itbis, PaymentForms paymentForms, SaleTaxesBody taxes) {}

    public record Withheld(String itbis, String isr) {}

    /** Sin documentos fiscales ni importes. */
    @Override
    public String toString() {
        return "Report607Body[month=" + month + ", rows=" + rows.size() + "]";
    }
}
