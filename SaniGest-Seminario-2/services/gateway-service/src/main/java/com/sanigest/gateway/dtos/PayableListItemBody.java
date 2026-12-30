package com.sanigest.gateway.dtos;

/**
 * Row of the accounts payable list (a purchase, an expense or an asset registered on credit or, with
 * {@code openingBalance}, an opening balance, without a purchase to open). Money as a string with 2 decimals; {@code supplierInvoiceNumber} and {@code ncf} are {@code null} if they have none.
 * {@code paid} is {@code total + debited - credited - balance}: the supplier's notes change the debt, they are not payments.
 */
public record PayableListItemBody(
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
    boolean openingBalance
) {}
