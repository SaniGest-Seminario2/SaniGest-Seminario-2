package com.sanigest.gateway.dtos.receivable;

import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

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
    @AllowedValues(of = InvoicePaymentStatus.class) String paymentStatus,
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
    @Nullable String lastReminderOn
) {}
