package com.sanigest.gateway.dtos.invoice;

import com.sanigest.contract.billing.v1.ElectronicInvoiceStatus;
import com.sanigest.contract.billing.v1.InvoicePaymentCondition;
import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.contract.billing.v1.InvoiceStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * Row of the invoice list; {@code dueDate} is {@code null} with CASH and {@code paymentStatus} in drafts.
 * {@code electronicStatus} is {@code null} if it is not electronic. */
public record InvoiceListItemBody(
    String id,
    String number,
    String customerId,
    String customerName,
    String issueDate,
    @Nullable String dueDate,
    @AllowedValues(of = InvoicePaymentCondition.class) String paymentCondition,
    String total,
    String balance,
    @AllowedValues(of = InvoicePaymentStatus.class) @Nullable String paymentStatus,
    @AllowedValues(of = InvoiceStatus.class) String status,
    @AllowedValues(of = ElectronicInvoiceStatus.class) @Nullable String electronicStatus,
    String credited
) {}
