package com.sanigest.gateway.dtos;

/**
 * Row of the invoice list; {@code dueDate} is {@code null} with CASH and {@code paymentStatus} in drafts.
 * {@code electronicStatus} is {@code null} if it is not electronic. */
public record InvoiceListItemBody(
    String id,
    String number,
    String customerId,
    String customerName,
    String issueDate,
    String dueDate,
    String paymentCondition,
    String total,
    String balance,
    String paymentStatus,
    String status,
    String electronicStatus,
    String credited
) {}
