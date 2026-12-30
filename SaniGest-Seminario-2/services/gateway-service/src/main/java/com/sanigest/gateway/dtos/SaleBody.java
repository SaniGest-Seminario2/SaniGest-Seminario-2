package com.sanigest.gateway.dtos;

/** One sale (issued invoice): row of the list and response of the record. Money as a string with 2 decimals. */
public record SaleBody(
    String invoiceId,
    String number,
    String ncf,
    String receiptType,
    String customerId,
    String customerName,
    String issueDate,
    String paymentCondition,
    String total,
    String collected,
    String balance,
    String paymentStatus,
    String credited
) {}
