package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * Record: the row's fields, the invoice's version and the collection history (empty without PAYMENTS_READ).
 * {@code isrWithheld} and {@code itbisWithheld}, what the customer withheld, are included in
 * {@code collected}; {@code isrWithholdable} and {@code itbisWithholdable} are the most they can still
 * withhold.
 */
public record ReceivableBody(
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
    String paymentStatus,
    int daysOverdue,
    long invoiceVersion,
    List<PaymentBody> payments,
    String credited,
    String isrWithheld,
    String itbisWithheld,
    String isrWithholdable,
    String itbisWithholdable,
    boolean openingBalance,
    /** Last payment reminder sent; {@code null} if none. */
    String lastReminderOn
) {}
