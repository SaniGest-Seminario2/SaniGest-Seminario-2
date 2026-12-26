package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * Ficha: los campos de la fila, la versión de la compra y el historial de pagos (del más antiguo al más reciente).
 * {@code isrWithheld} e {@code itbisWithheld} están incluidos en {@code paid}.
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
