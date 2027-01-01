package com.sanigest.gateway.dtos.invoice;

import com.sanigest.contract.billing.v1.IncomeType;
import com.sanigest.contract.billing.v1.InvoicePaymentCondition;
import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.contract.billing.v1.InvoiceReceiptType;
import com.sanigest.contract.billing.v1.InvoiceStatus;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.gateway.dtos.common.DocumentRefBody;
import com.sanigest.gateway.dtos.sale.SaleTaxesBody;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * An invoice's record. Money, quantities and rates are decimal strings; optional ones without a value are {@code null}.
 * {@code ncf} and {@code paymentStatus} are {@code null} in drafts; {@code credited} is the sum of its credit notes; {@code electronic}, if it is not electronic. {@code paymentMethod} and
 * {@code paymentAccount} (id) are only in cash ones that recorded them. {@code isrWithheld} and
 * {@code itbisWithheld} is what the customer withheld in their payments; {@code quote}, the quote it came from, and
 * {@code recurringInvoiceId}, the recurring invoice that created it. {@code taxes} is inside the total. {@code warehouseId} is the warehouse
 * the goods left from.
 */
public record InvoiceBody(
    String id,
    long companyId,
    String number,
    @AllowedValues(of = InvoiceStatus.class) String status,
    @AllowedValues(of = InvoiceReceiptType.class) String receiptType,
    @Nullable String ncf,
    String customerId,
    String customerName,
    @Nullable String customerTaxId,
    @AllowedValues(of = InvoicePaymentCondition.class) String paymentCondition,
    String issueDate,
    @Nullable String dueDate,
    @Nullable String notes,
    @AllowedValues(of = PaymentMethod.class) @Nullable String paymentMethod,
    @Nullable String paymentAccount,
    @Nullable String paymentReference,
    List<InvoiceLineBody> lines,
    InvoiceAmountsBody totals,
    String balance,
    @AllowedValues(of = InvoicePaymentStatus.class) @Nullable String paymentStatus,
    long version,
    Instant createdAt,
    Instant updatedAt,
    @Nullable ElectronicInvoiceBody electronic,
    @Nullable String issuerName,
    @Nullable String issuerTaxId,
    String credited,
    @Nullable IssuerDetailsBody issuer,
    @Nullable String ncfExpiresOn,
    String isrWithheld,
    String itbisWithheld,
    @Nullable DocumentRefBody quote,
    @Nullable String recurringInvoiceId,
    @AllowedValues(of = IncomeType.class) String incomeType,
    SaleTaxesBody taxes,
    @Nullable String warehouseId
) {

    /** Without NCF, document, notes or amounts: an accidental log must not record fiscal data. */
    @Override
    public String toString() {
        return "InvoiceBody[id=" + id + ", status=" + status + "]";
    }
}
