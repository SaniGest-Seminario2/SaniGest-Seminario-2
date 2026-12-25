package com.sanigest.gateway.dtos;

/** Fila del listado de cuentas por cobrar (una factura emitida a crédito). Dinero como string con 2 decimales. */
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
    String paymentStatus,
    int daysOverdue,
    String credited
) {}
