package com.sanigest.gateway.dtos.purchase;

import com.sanigest.contract.purchasing.v1.AssetCategory;
import com.sanigest.contract.purchasing.v1.CostType;
import com.sanigest.contract.purchasing.v1.PaymentCondition;
import com.sanigest.contract.purchasing.v1.PurchasePaymentStatus;
import com.sanigest.contract.purchasing.v1.PurchaseStatus;
import com.sanigest.contract.purchasing.v1.PurchaseType;
import com.sanigest.contract.purchasing.v1.ReceiptType;
import com.sanigest.contract.purchasing.v1.ReceptionStatus;
import com.sanigest.contract.purchasing.v1.SupplierPaymentMethod;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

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
    @AllowedValues(of = PurchaseType.class) String type,
    @AllowedValues(of = PurchaseStatus.class) String status,
    String supplierId,
    String supplierName,
    String documentDate,
    @Nullable String supplierInvoiceNumber,
    @AllowedValues(of = ReceiptType.class) String receiptType,
    @Nullable String ncf,
    @AllowedValues(of = PaymentCondition.class) String paymentCondition,
    @Nullable String dueDate,
    @Nullable String notes,
    @AllowedValues(of = SupplierPaymentMethod.class) @Nullable String paymentMethod,
    @Nullable String paymentAccount,
    @Nullable String paymentReference,
    List<PurchaseLineBody> lines,
    @AllowedValues(of = ReceptionStatus.class) @Nullable String receptionStatus,
    @Nullable String warehouse,
    @Nullable String warehouseId,
    @AllowedValues(of = AssetCategory.class) @Nullable String assetCategory,
    @Nullable PurchaseExpenseBody expense,
    @AllowedValues(of = CostType.class) String costType,
    String goodsAmount,
    String servicesAmount,
    String subtotal,
    String discount,
    String itbis,
    String total,
    String credited,
    String debited,
    String balance,
    @AllowedValues(of = PurchasePaymentStatus.class) @Nullable String paymentStatus,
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
