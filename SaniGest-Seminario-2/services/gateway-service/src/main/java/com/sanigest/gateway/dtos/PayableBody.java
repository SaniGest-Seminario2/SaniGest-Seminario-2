package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * Record: the row's fields, the purchase's version and the payment history (from oldest to most recent).
 * {@code isrWithheld} and {@code itbisWithheld} are included in {@code paid}.
 */
public record PayableBody(
    String purchaseId,
    String purchaseNumber,
    String type,
    String concept,
    int lineCount,
    String supplierId,
    String supplierName,
    String supplierInvoiceNumber,
    String ncf,
    String documentDate,
    String dueDate,
    String total,
    String credited,
    String debited,
    String paid,
    String balance,
    String paymentStatus,
    int daysOverdue,
    long purchaseVersion,
    List<PaymentBody> payments,
    String isrWithheld,
    String itbisWithheld,
    WithholdableBody withholdable,
    boolean openingBalance
) {}
