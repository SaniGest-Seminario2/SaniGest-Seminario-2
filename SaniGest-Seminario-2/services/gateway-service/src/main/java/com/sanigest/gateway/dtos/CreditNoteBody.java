package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * Credit note. {@code refunded} is the part of the total refunded in money ({@code "0.00"} if it only lowered the
 * balance); {@code refund*} are {@code null} without a refund and {@code electronic}, if it is not electronic.
 * {@code itbisExcluded}: issued more than 30 days after the invoice, it does not return the ITBIS. {@code taxes} is
 * inside the total.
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

    /** @param line position of the line on the invoice, from 0 */
    public record Line(int line, String productName, String productType, String quantity, String unitPrice,
        String discountPercent, String itbisRate, boolean itbisExempt, String subtotal, String discount, String itbis,
        String total, String unit) {}

    /** No fiscal data. */
    @Override
    public String toString() {
        return "CreditNoteBody[id=" + id + "]";
    }
}
