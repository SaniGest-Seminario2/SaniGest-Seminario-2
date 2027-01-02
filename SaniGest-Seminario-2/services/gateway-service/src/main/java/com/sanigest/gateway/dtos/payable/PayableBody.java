package com.sanigest.gateway.dtos.payable;

import com.sanigest.contract.purchasing.v1.PurchasePaymentStatus;
import com.sanigest.contract.purchasing.v1.PurchaseType;
import com.sanigest.gateway.dtos.receivable.PaymentBody;
import com.sanigest.gateway.dtos.receivable.WithholdableBody;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Record: the row's fields, the purchase's version and the payment history (from oldest to most recent).
 * {@code isrWithheld} and {@code itbisWithheld} are included in {@code paid}.
 */
public record PayableBody(
    String purchaseId,
    String purchaseNumber,
    @AllowedValues(of = PurchaseType.class) String type,
    String concept,
    int lineCount,
    String supplierId,
    String supplierName,
    @Nullable String supplierInvoiceNumber,
    @Nullable String ncf,
    String documentDate,
    String dueDate,
    String total,
    String credited,
    String debited,
    String paid,
    String balance,
    @AllowedValues(of = PurchasePaymentStatus.class) String paymentStatus,
    int daysOverdue,
    long purchaseVersion,
    List<PaymentBody> payments,
    String isrWithheld,
    String itbisWithheld,
    WithholdableBody withholdable,
    boolean openingBalance
) {}
