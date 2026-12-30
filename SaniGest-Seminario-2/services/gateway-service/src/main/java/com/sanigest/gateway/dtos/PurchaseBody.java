package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * Record of a purchase, expense or asset. Money, quantities and rates are decimal strings; optional ones without a value are
 * {@code null}. {@code paymentStatus} is {@code null} in drafts. {@code paymentMethod} and {@code paymentAccount} (id) are
 * only in the cash ones that recorded them. {@code credited} and {@code debited} add up its supplier notes; {@code total} is
 * the invoice's. {@code isrWithheld} and {@code itbisWithheld} is what was withheld in its payments.
 */
public record PurchaseBody(
    String id,
    long companyId,
    String number,
    String type,
    String status,
    String supplierId,
    String supplierName,
    String documentDate,
    String supplierInvoiceNumber,
    String receiptType,
    String ncf,
    String paymentCondition,
    String dueDate,
    String notes,
    String paymentMethod,
    String paymentAccount,
    String paymentReference,
    List<PurchaseLineBody> lines,
    String receptionStatus,
    String warehouse,
    String assetCategory,
    PurchaseExpenseBody expense,
    String costType,
    String goodsAmount,
    String servicesAmount,
    String subtotal,
    String discount,
    String itbis,
    String total,
    String credited,
    String debited,
    String balance,
    String paymentStatus,
    long version,
    String createdBy,
    Instant createdAt,
    Instant updatedAt,
    String isrWithheld,
    String itbisWithheld,
    PurchaseTaxesBody taxes
) {

    /** Without NCF, notes or amounts: an accidental log must not record fiscal data. */
    @Override
    public String toString() {
        return "PurchaseBody[id=" + id + ", type=" + type + ", status=" + status + "]";
    }
}
