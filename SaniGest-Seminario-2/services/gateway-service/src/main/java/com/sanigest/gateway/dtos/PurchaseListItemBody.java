package com.sanigest.gateway.dtos;

/** Row of the list of purchases and expenses; {@code lineCount} is 0 in expenses. */
public record PurchaseListItemBody(
    String id,
    String number,
    String concept,
    int lineCount,
    String supplierId,
    String supplierName,
    String documentDate,
    String type,
    String total,
    String credited,
    String debited,
    String balance,
    String paymentStatus,
    String status
) {}
