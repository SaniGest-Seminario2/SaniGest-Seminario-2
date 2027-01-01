package com.sanigest.gateway.dtos.invoice;

import com.sanigest.contract.billing.v1.InvoiceProductType;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.gateway.dtos.sale.SaleTaxesBody;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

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
    @Nullable String customerTaxId,
    String issuerName,
    String issuerTaxId,
    String issueDate,
    String reason,
    boolean restocked,
    List<Line> lines,
    InvoiceAmountsBody totals,
    String refunded,
    @AllowedValues(of = PaymentMethod.class) @Nullable String refundMethod,
    @Nullable String refundAccount,
    @Nullable String refundReference,
    String createdBy,
    Instant createdAt,
    @Nullable ElectronicInvoiceBody electronic,
    @Nullable IssuerDetailsBody issuer,
    boolean itbisExcluded,
    SaleTaxesBody taxes
) {

    /** @param line position of the line on the invoice, from 0 */
    public record Line(
        int line,
        String productName,
        @AllowedValues(of = InvoiceProductType.class) String productType,
        String quantity,
        String unitPrice,
        String discountPercent,
        String itbisRate,
        boolean itbisExempt,
        String subtotal,
        String discount,
        String itbis,
        String total,
        @AllowedValues(of = ProductUnit.class) @Nullable String unit,
        @Nullable String lot,
        List<String> serials
    ) {}

    /** No fiscal data. */
    @Override
    public String toString() {
        return "CreditNoteBody[id=" + id + "]";
    }
}
