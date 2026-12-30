package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * An invoice's record. Money, quantities and rates are decimal strings; optional ones without a value are {@code null}.
 * {@code ncf} and {@code paymentStatus} are {@code null} in drafts; {@code credited} is the sum of its credit notes; {@code electronic}, if it is not electronic. {@code paymentMethod} and
 * {@code paymentAccount} (id) are only in cash ones that recorded them. {@code isrWithheld} and
 * {@code itbisWithheld} is what the customer withheld in their payments; {@code quote}, the quote it came from, and
 * {@code recurringInvoiceId}, the recurring invoice that created it. {@code taxes} is inside the total.
 */
public record InvoiceBody(
    String id,
    long companyId,
    String number,
    String status,
    String receiptType,
    String ncf,
    String customerId,
    String customerName,
    String customerTaxId,
    String paymentCondition,
    String issueDate,
    String dueDate,
    String notes,
    String paymentMethod,
    String paymentAccount,
    String paymentReference,
    List<InvoiceLineBody> lines,
    InvoiceAmountsBody totals,
    String balance,
    String paymentStatus,
    long version,
    Instant createdAt,
    Instant updatedAt,
    ElectronicInvoiceBody electronic,
    String issuerName,
    String issuerTaxId,
    String credited,
    IssuerDetailsBody issuer,
    String ncfExpiresOn,
    String isrWithheld,
    String itbisWithheld,
    DocumentRefBody quote,
    String recurringInvoiceId,
    String incomeType,
    SaleTaxesBody taxes
) {

    /** Without NCF, document, notes or amounts: an accidental log must not record fiscal data. */
    @Override
    public String toString() {
        return "InvoiceBody[id=" + id + ", status=" + status + "]";
    }
}
