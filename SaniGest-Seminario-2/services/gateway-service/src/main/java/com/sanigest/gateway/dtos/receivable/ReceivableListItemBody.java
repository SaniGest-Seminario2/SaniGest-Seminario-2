package com.sanigest.gateway.dtos.receivable;

import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.gateway.openapi.AllowedValues;

/**
 * Row of the accounts receivable list: an invoice issued on credit or, with {@code openingBalance}, an opening balance
 * (without an {@code ncf} or an invoice to open). Money as a string with 2 decimals.
 */
public record ReceivableListItemBody(
    String invoiceId,
    String invoiceNumber,
    String ncf,
    String customerId,
    String customerName,
    String issueDate,
    String dueDate,
    String total,
    String collected,
    String balance,
    @AllowedValues(of = InvoicePaymentStatus.class) String paymentStatus,
    int daysOverdue,
    String credited,
    boolean openingBalance
) {}
