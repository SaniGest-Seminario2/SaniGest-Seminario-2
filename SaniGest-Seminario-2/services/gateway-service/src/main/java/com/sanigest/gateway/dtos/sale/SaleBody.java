package com.sanigest.gateway.dtos.sale;

import com.sanigest.contract.billing.v1.InvoicePaymentCondition;
import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.contract.billing.v1.InvoiceReceiptType;
import com.sanigest.gateway.openapi.AllowedValues;

/** One sale (issued invoice): row of the list and response of the record. Money as a string with 2 decimals. */
public record SaleBody(
    String invoiceId,
    String number,
    String ncf,
    @AllowedValues(of = InvoiceReceiptType.class) String receiptType,
    String customerId,
    String customerName,
    String issueDate,
    @AllowedValues(of = InvoicePaymentCondition.class) String paymentCondition,
    String total,
    String collected,
    String balance,
    @AllowedValues(of = InvoicePaymentStatus.class) String paymentStatus,
    String credited
) {}
