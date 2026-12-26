package com.sanigest.gateway.dtos;

/** Fila del listado de compras y gastos; {@code lineCount} es 0 en los gastos. */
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
