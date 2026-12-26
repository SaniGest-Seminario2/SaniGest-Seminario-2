package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * Nota de crédito. {@code refunded} es la parte del total devuelta en dinero ({@code "0.00"} si solo bajó el saldo);
 * {@code refund*} son {@code null} sin devolución y {@code electronic}, si no es electrónica.
 * {@code itbisExcluded}: emitida a más de 30 días de la factura, no devuelve el ITBIS. {@code taxes} está dentro del
 * total.
 */
public record CreditNoteBody(
    String id,
    String number,
    String ncf,
    String invoiceId,
    String invoiceNumber,
    String invoiceNcf,
    String customerName,
    String customerTaxId,
    String issuerName,
    String issuerTaxId,
    String issueDate,
    String reason,
    boolean restocked,
    List<Line> lines,
    InvoiceAmountsBody totals,
    String refunded,
    String refundMethod,
    String refundAccount,
    String refundReference,
    String createdBy,
    Instant createdAt,
    ElectronicInvoiceBody electronic,
    IssuerDetailsBody issuer,
    boolean itbisExcluded,
    SaleTaxesBody taxes
) {

    /** @param line posición de la línea en la factura, desde 0 */
    public record Line(int line, String productName, String productType, String quantity, String unitPrice,
        String discountPercent, String itbisRate, boolean itbisExempt, String subtotal, String discount, String itbis,
        String total, String unit) {}

    /** Sin datos fiscales. */
    @Override
    public String toString() {
        return "CreditNoteBody[id=" + id + "]";
    }
}
